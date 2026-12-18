package com.roottools.macchanger.xposed

import android.net.MacAddress
import android.os.Build
import com.roottools.macchanger.XposedBridgeStatus
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class WifiMacHookEntry : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[MacChangerHook]"
        private val MAC_REGEX = Regex("^([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}$")
        private val wifiHooked = AtomicBoolean(false)
        private val proactiveGuard = ThreadLocal<Boolean>()
        private val statusLock = Any()
        private val headerLines = mutableListOf<String>()
        private val eventLines = ArrayDeque<String>()
        private const val MAX_EVENT_LINES = 25
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            XposedBridgeStatus.MODULE_PACKAGE -> hookSelfModuleCheck(lpparam.classLoader)
            "android" -> hookSystemServer(lpparam.classLoader)
        }
    }

    private fun hookSelfModuleCheck(classLoader: ClassLoader) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                "com.roottools.macchanger.XposedBridgeStatus",
                classLoader,
                "isModuleActive",
                XC_MethodReplacement.returnConstant(true)
            )
            XposedBridge.log("$TAG Self-hook active in ${XposedBridgeStatus.MODULE_PACKAGE}")
        }.onFailure {
            XposedBridge.log("$TAG Self-hook failed: ${it.message}")
        }
    }

    private fun hookSystemServer(systemClassLoader: ClassLoader) {
        recordHeader("INIT: system_server loaded (API ${Build.VERSION.SDK_INT})")

        // 1) 若 WifiNative 已在目前 ClassLoader，直接 Hook
        val directWifiNative = XposedHelpers.findClassIfExists(
            "com.android.server.wifi.WifiNative",
            systemClassLoader
        )
        if (directWifiNative != null) {
            hookWifiStack(systemClassLoader, "direct")
            return
        }

        // 2) Android 12–15+ Wi-Fi Mainline (service-wifi.jar) 經由 SystemServiceManager 獨立 ClassLoader 載入
        runCatching {
            val ssmClass = XposedHelpers.findClass(
                "com.android.server.SystemServiceManager",
                systemClassLoader
            )

            XposedBridge.hookAllMethods(ssmClass, "startServiceFromJar", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val className = param.args.firstOrNull() as? String ?: return
                    if (className.contains("WifiService", ignoreCase = true)) {
                        val serviceObj = param.result ?: return
                        val cl = serviceObj.javaClass.classLoader ?: return
                        recordHeader("CAPTURED: startServiceFromJar -> $className")
                        hookWifiStack(cl, "startServiceFromJar")
                    }
                }
            })

            XposedBridge.hookAllMethods(ssmClass, "startService", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val serviceObj = param.result ?: return
                    val name = serviceObj.javaClass.name
                    if (name.contains("WifiService", ignoreCase = true)) {
                        val cl = serviceObj.javaClass.classLoader ?: return
                        recordHeader("CAPTURED: startService -> $name")
                        hookWifiStack(cl, "startService")
                    }
                }
            })

            recordHeader("WAITING: Hooked SystemServiceManager, waiting for service-wifi.jar")
        }.onFailure {
            recordHeader("ERR: Failed hooking SystemServiceManager: ${it.message}")
        }
    }

    private fun hookWifiStack(wifiClassLoader: ClassLoader, source: String) {
        if (!wifiHooked.compareAndSet(false, true)) return
        recordHeader("HOOKING: service-wifi via $source (${wifiClassLoader.javaClass.simpleName})")

        var hookedCount = 0

        // --- 1. WifiNative (Android 9–15 全版本方法名覆蓋) ---
        val wifiNativeClass = XposedHelpers.findClassIfExists(
            "com.android.server.wifi.WifiNative",
            wifiClassLoader
        )
        if (wifiNativeClass != null) {
            val macMethods = wifiNativeClass.declaredMethods
                .filter { it.name.contains("Mac", ignoreCase = true) }
                .joinToString(", ") { m ->
                    "${m.name}(${m.parameterTypes.joinToString(",") { it.simpleName }})"
                }
            recordHeader("WifiNative MAC methods: $macMethods")

            // 偵測主動呼叫應使用的方法名（Android 12+ 為 setStaMacAddress，舊版為 setMacAddress）
            val proactiveSetMethod = when {
                wifiNativeClass.declaredMethods.any { it.name == "setStaMacAddress" } -> "setStaMacAddress"
                wifiNativeClass.declaredMethods.any { it.name == "setMacAddress" } -> "setMacAddress"
                else -> null
            }

            hookedCount += hookSetMacMethods(wifiNativeClass, "WifiNative", "setStaMacAddress")
            hookedCount += hookSetMacMethods(wifiNativeClass, "WifiNative", "setMacAddress")
            hookedCount += hookGetFactoryMacMethods(wifiNativeClass, "WifiNative", "getStaFactoryMacAddress")
            hookedCount += hookGetFactoryMacMethods(wifiNativeClass, "WifiNative", "getFactoryMacAddress")

            if (proactiveSetMethod != null) {
                hookedCount += hookInterfaceSetupMethods(
                    wifiNativeClass,
                    "setupInterfaceForClientInConnectivityMode",
                    proactiveSetMethod
                )
                hookedCount += hookInterfaceSetupMethods(
                    wifiNativeClass,
                    "setupInterfaceForClientInScanMode",
                    proactiveSetMethod
                )
                hookedCount += hookInterfaceSetupMethods(
                    wifiNativeClass,
                    "setupInterfaceForClientMode",
                    proactiveSetMethod
                )
            }
        } else {
            recordHeader("WARN: com.android.server.wifi.WifiNative not found in $source")
        }

        // --- 2. WifiVendorHal (Android 9–14 HIDL / 混合 HAL) ---
        val vendorHalClass = XposedHelpers.findClassIfExists(
            "com.android.server.wifi.WifiVendorHal",
            wifiClassLoader
        )
        if (vendorHalClass != null) {
            val halMacMethods = vendorHalClass.declaredMethods
                .filter { it.name.contains("Mac", ignoreCase = true) }
                .joinToString(", ") { m ->
                    "${m.name}(${m.parameterTypes.joinToString(",") { it.simpleName }})"
                }
            recordHeader("WifiVendorHal MAC methods: $halMacMethods")

            hookedCount += hookSetMacMethods(vendorHalClass, "WifiVendorHal", "setStaMacAddress")
            hookedCount += hookSetMacMethods(vendorHalClass, "WifiVendorHal", "setMacAddress")
            hookedCount += hookGetFactoryMacMethods(vendorHalClass, "WifiVendorHal", "getStaFactoryMacAddress")
            hookedCount += hookGetFactoryMacMethods(vendorHalClass, "WifiVendorHal", "getFactoryMacAddress")
        }

        // --- 3. Android 13/14/15 HAL Wrappers (AIDL / HIDL 獨立介面類別) ---
        val halWrapperNames = listOf(
            "com.android.server.wifi.hal.WifiStaIface",
            "com.android.server.wifi.hal.WifiStaIfaceAidlImpl",
            "com.android.server.wifi.hal.WifiStaIfaceHidlImpl"
        )
        for (wrapperName in halWrapperNames) {
            val wrapperClass = XposedHelpers.findClassIfExists(wrapperName, wifiClassLoader) ?: continue
            val shortName = wrapperName.substringAfterLast('.')
            hookedCount += hookSetMacMethods(wrapperClass, shortName, "setMacAddress")
            hookedCount += hookGetFactoryMacMethods(wrapperClass, shortName, "getFactoryMacAddress")
        }

        recordHeader("READY: Hooked $hookedCount Wi-Fi MAC methods")
    }

    private fun hookSetMacMethods(clazz: Class<*>, tag: String, methodName: String): Int {
        return runCatching {
            val hooks = XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
                    val spoofMac = readTargetSpoofMac() ?: return

                    val args = param.args ?: return
                    if (args.size >= 2 && args[0] is String && args[1] is MacAddress) {
                        val iface = args[0] as String
                        if (!isTargetWlanInterface(iface)) return
                        val orig = args[1] as MacAddress
                        if (orig != spoofMac) {
                            args[1] = spoofMac
                            recordEvent("INTERCEPT $tag.$methodName($iface): $orig -> $spoofMac")
                        }
                    } else if (args.size == 1 && args[0] is MacAddress) {
                        val iface = resolveWrapperIfaceName(param.thisObject)
                        if (iface != null && !isTargetWlanInterface(iface)) return
                        val orig = args[0] as MacAddress
                        if (orig != spoofMac) {
                            args[0] = spoofMac
                            recordEvent("INTERCEPT $tag.$methodName(${iface ?: "sta"}): $orig -> $spoofMac")
                        }
                    }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
                    if (readTargetSpoofMac() == null) return
                    val args = param.args ?: return
                    val iface = (args.firstOrNull() as? String) ?: resolveWrapperIfaceName(param.thisObject)
                    if (iface != null && !isTargetWlanInterface(iface)) return
                    recordEvent("RESULT $tag.$methodName(${iface ?: "sta"}) = ${param.result}")
                }
            })
            if (hooks.isNotEmpty()) {
                recordHeader("HOOKED: $tag.$methodName (${hooks.size})")
            }
            hooks.size
        }.onFailure {
            recordHeader("ERR hook $tag.$methodName: ${it.message}")
        }.getOrDefault(0)
    }

    private fun hookGetFactoryMacMethods(clazz: Class<*>, tag: String, methodName: String): Int {
        return runCatching {
            val hooks = XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
                    val spoofMac = readTargetSpoofMac() ?: return

                    val args = param.args
                    val iface = if (args != null && args.isNotEmpty() && args[0] is String) {
                        args[0] as String
                    } else {
                        resolveWrapperIfaceName(param.thisObject)
                    }
                    if (iface != null && !isTargetWlanInterface(iface)) return

                    when (val orig = param.result) {
                        is MacAddress -> {
                            if (orig != spoofMac) {
                                param.result = spoofMac
                                recordEvent("SPOOF $tag.$methodName(${iface ?: "sta"}): $orig -> $spoofMac")
                            }
                        }
                        is String -> {
                            if (!orig.equals(spoofMac.toString(), ignoreCase = true)) {
                                param.result = spoofMac.toString()
                                recordEvent("SPOOF $tag.$methodName(${iface ?: "sta"}): $orig -> $spoofMac")
                            }
                        }
                    }
                }
            })
            if (hooks.isNotEmpty()) {
                recordHeader("HOOKED: $tag.$methodName (${hooks.size})")
            }
            hooks.size
        }.onFailure {
            recordHeader("ERR hook $tag.$methodName: ${it.message}")
        }.getOrDefault(0)
    }

    private fun hookInterfaceSetupMethods(
        wifiNativeClass: Class<*>,
        methodName: String,
        proactiveSetMethod: String
    ): Int {
        return runCatching {
            val hooks = XposedBridge.hookAllMethods(wifiNativeClass, methodName, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
                    val iface = param.result as? String ?: return
                    if (!isTargetWlanInterface(iface)) return

                    val spoofMac = readTargetSpoofMac() ?: return
                    if (proactiveGuard.get() == true) return

                    proactiveGuard.set(true)
                    try {
                        val applied = XposedHelpers.callMethod(
                            param.thisObject,
                            proactiveSetMethod,
                            iface,
                            spoofMac
                        )
                        recordEvent("PROACTIVE $methodName($iface) -> $proactiveSetMethod($spoofMac) = $applied")
                    } catch (t: Throwable) {
                        recordEvent("ERR proactive $proactiveSetMethod after $methodName: ${t.message}")
                    } finally {
                        proactiveGuard.set(false)
                    }
                }
            })
            if (hooks.isNotEmpty()) {
                recordHeader("HOOKED: WifiNative.$methodName -> $proactiveSetMethod (${hooks.size})")
            }
            hooks.size
        }.onFailure {
            recordHeader("ERR hook WifiNative.$methodName: ${it.message}")
        }.getOrDefault(0)
    }

    private fun isTargetWlanInterface(iface: String): Boolean {
        return iface == "wlan0"
    }

    private fun resolveWrapperIfaceName(instance: Any?): String? {
        if (instance == null) return null
        return runCatching {
            XposedHelpers.callMethod(instance, "getName") as? String
        }.getOrNull() ?: runCatching {
            XposedHelpers.getObjectField(instance, "mIfaceName") as? String
        }.getOrNull()
    }

    /**
     * 即時讀取使用者設定的偽裝 MAC。
     * 優先讀取 /data/system/mac_changer_target.conf，若不存在則退回 XSharedPreferences。
     */
    private fun readTargetSpoofMac(): MacAddress? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null

        // 1) 優先讀取 /data/system/mac_changer_target.conf
        runCatching {
            val file = File(XposedBridgeStatus.HOOK_CONFIG_PATH)
            if (file.exists() && file.canRead()) {
                val content = file.readText().trim()
                if (content.equals("OFF", ignoreCase = true) || content.isEmpty()) {
                    return null
                }
                if (MAC_REGEX.matches(content)) {
                    return MacAddress.fromString(content.lowercase(Locale.US))
                }
            }
        }

        // 2) 備援：XSharedPreferences (LSPosed New XSharedPreferences)
        return runCatching {
            val prefs = XSharedPreferences(
                XposedBridgeStatus.MODULE_PACKAGE,
                XposedBridgeStatus.PREFS_NAME
            )
            prefs.reload()
            if (!prefs.getBoolean(XposedBridgeStatus.KEY_SPOOF_ENABLED, false)) {
                return null
            }
            val mac = prefs.getString(XposedBridgeStatus.KEY_SPOOF_MAC, null)?.trim()
            if (mac != null && MAC_REGEX.matches(mac)) {
                MacAddress.fromString(mac.lowercase(Locale.US))
            } else {
                null
            }
        }.getOrNull()
    }

    private fun recordHeader(message: String) {
        XposedBridge.log("$TAG $message")
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(statusLock) {
            headerLines.add("[$time] $message")
            flushStatusFileLocked()
        }
    }

    private fun recordEvent(message: String) {
        XposedBridge.log("$TAG $message")
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(statusLock) {
            eventLines.addLast("[$time] $message")
            while (eventLines.size > MAX_EVENT_LINES) {
                eventLines.removeFirst()
            }
            flushStatusFileLocked()
        }
    }

    private fun flushStatusFileLocked() {
        runCatching {
            val content = buildString {
                headerLines.forEach { appendLine(it) }
                if (eventLines.isNotEmpty()) {
                    appendLine("--- Recent Intercepts ---")
                    eventLines.forEach { appendLine(it) }
                }
            }.trimEnd()
            val file = File(XposedBridgeStatus.HOOK_STATUS_PATH)
            file.writeText(content)
            file.setReadable(true, false)
        }
    }
}
