package com.roottools.macchanger

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class RootStatus {
    CHECKING,
    GRANTED,
    DENIED
}

enum class LspStatus {
    CHECKING,
    ACTIVE_HOOKED,
    ACTIVE_NO_WIFI_HOOK,
    INACTIVE
}

enum class LogLevel {
    INFO,
    SUCCESS,
    ERROR
}

data class ConsoleLogEntry(
    val id: Long,
    val timestamp: String,
    val level: LogLevel,
    val title: String,
    val detail: String? = null
)

class MacChangerController(
    context: Context,
    private val scope: CoroutineScope
) {
    private val macManager = MacAddressManager(context)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var nextLogId = 1L

    var rootStatus by mutableStateOf(RootStatus.CHECKING)
        private set

    var lspStatus by mutableStateOf(LspStatus.CHECKING)
        private set

    var currentMac by mutableStateOf<String?>(null)
        private set

    var originalMac by mutableStateOf(macManager.getOriginalMac())
        private set

    var targetMacInput by mutableStateOf(MacAddressManager.DEFAULT_TARGET_MAC)

    var isBusy by mutableStateOf(false)
        private set

    var busyMessage by mutableStateOf("")
        private set

    val logs = mutableStateListOf<ConsoleLogEntry>()

    val targetMacValidation: MacValidationResult
        get() = MacAddressManager.validateAndNormalize(targetMacInput)

    val isTargetMacValid: Boolean
        get() = targetMacValidation is MacValidationResult.Valid

    fun onTargetMacInputChanged(raw: String) {
        val normalized = MacAddressManager.normalizeMacOrNull(raw)
        targetMacInput = normalized ?: raw
    }

    fun generateRandomTargetMac() {
        if (isBusy) return
        val generated = MacAddressManager.generateRandomValidMac()
        targetMacInput = generated
        appendInfo("隨機產生 MAC", "已生成合法單播隨機 MAC：$generated")
    }

    fun initialize() {
        if (isBusy) return
        scope.launch {
            isBusy = true
            busyMessage = "正在檢查 Root 與 LSPosed 狀態..."
            rootStatus = RootStatus.CHECKING
            lspStatus = LspStatus.CHECKING
            appendInfo("啟動檢查", "正在驗證 Root 權限、LSPosed 模組與 wlan0 狀態...")

            val (granted, idResult) = RootShellExecutor.checkRootAccess()
            appendShellResult(idResult)

            if (!granted) {
                rootStatus = RootStatus.DENIED
                lspStatus = if (XposedBridgeStatus.isModuleActive()) {
                    LspStatus.ACTIVE_NO_WIFI_HOOK
                } else {
                    LspStatus.INACTIVE
                }
                currentMac = null
                appendError("Root 未授權", "無法取得 su 權限，請確認裝置已 Root 並允許本 App 的超級使用者請求。")
                isBusy = false
                busyMessage = ""
                return@launch
            }

            rootStatus = RootStatus.GRANTED
            appendSuccess("Root 已授權", "已取得 uid=0 超級使用者權限。")

            checkLsposedStatusInternal(verbose = true)

            // 關鍵邏輯：首次啟動且尚未備份 original_mac 時，從 sysfs 讀取並永久備份
            if (macManager.getOriginalMac() == null) {
                val sysfsMac = macManager.readSysfsMac { appendShellResult(it) }
                if (sysfsMac != null) {
                    val saved = macManager.saveOriginalMacIfAbsent(sysfsMac)
                    originalMac = macManager.getOriginalMac()
                    if (saved) {
                        appendSuccess("自動備份原廠 MAC", "已將 $sysfsMac 永久儲存為原廠預設 MAC (original_mac)。")
                    }
                } else {
                    appendError("備份失敗", "無法從 /sys/class/net/wlan0/address 讀取有效的原廠 MAC。")
                }
            } else {
                originalMac = macManager.getOriginalMac()
                appendInfo("已載入原廠 MAC 備份", "original_mac = $originalMac（不會自動覆寫）")
            }

            refreshCurrentMacInternal()

            isBusy = false
            busyMessage = ""
        }
    }

    fun refreshStatus() {
        if (isBusy) return
        if (rootStatus != RootStatus.GRANTED) {
            initialize()
            return
        }
        scope.launch {
            isBusy = true
            busyMessage = "重新整理 wlan0 狀態..."
            checkLsposedStatusInternal(verbose = false)
            if (macManager.getOriginalMac() == null) {
                val sysfsMac = macManager.readSysfsMac { appendShellResult(it) }
                if (sysfsMac != null && macManager.saveOriginalMacIfAbsent(sysfsMac)) {
                    originalMac = macManager.getOriginalMac()
                    appendSuccess("自動備份原廠 MAC", "已將 $sysfsMac 永久儲存為原廠預設 MAC (original_mac)。")
                }
            }
            refreshCurrentMacInternal()
            isBusy = false
            busyMessage = ""
        }
    }

    fun inspectHookLog() {
        if (isBusy) return
        if (rootStatus != RootStatus.GRANTED) {
            appendError("權限不足", "需要 Root 權限才能讀取 system_server Hook 紀錄。")
            return
        }
        scope.launch {
            isBusy = true
            busyMessage = "讀取 LSPosed Hook 紀錄..."
            checkLsposedStatusInternal(verbose = true)
            isBusy = false
            busyMessage = ""
        }
    }

    fun applyTargetMac() {
        if (isBusy) return
        val normalized = MacAddressManager.normalizeMacOrNull(targetMacInput)
        if (normalized == null) {
            appendError("格式錯誤", "無效的 MAC 位址：$targetMacInput")
            return
        }
        targetMacInput = normalized
        executeMacChangeFlow(
            targetMac = normalized,
            enableHookSpoof = true,
            actionName = "一鍵修改 MAC"
        )
    }

    fun restoreOriginalMac() {
        if (isBusy) return
        if (rootStatus != RootStatus.GRANTED) {
            appendError("權限不足", "尚未取得 Root 權限，無法執行一鍵還原原廠 MAC。")
            return
        }
        val savedOriginal = macManager.getOriginalMac()
        scope.launch {
            isBusy = true
            busyMessage = "正在還原原廠 MAC..."
            appendInfo(
                "一鍵還原原廠 MAC",
                if (savedOriginal != null) {
                    "關閉 LSPosed 偽裝並還原至原廠 MAC（備份值：$savedOriginal）"
                } else {
                    "尚未有原廠備份紀錄，將關閉 LSPosed 偽裝並重載 Wi-Fi 以從硬體讀取真原廠 MAC"
                }
            )

            // 1) 先將 LSPosed 偽裝設為 OFF，解除 system_server 攔截
            val synced = macManager.syncHookConfig(spoofMac = null) { res ->
                appendShellResult(res)
            }
            if (!synced) {
                appendError("關閉 Hook 偽裝失敗", "寫入 ${XposedBridgeStatus.HOOK_CONFIG_PATH} 失敗。")
            }

            // 2) 若有備份原廠 MAC 則走完整 ip link + Wi-Fi 重載；若無備份則重載 Wi-Fi 由硬體重新載入
            if (savedOriginal != null) {
                macManager.applyMacAddress(savedOriginal) { res ->
                    appendShellResult(res)
                }
            } else {
                macManager.reloadWifiService { res ->
                    appendShellResult(res)
                }
            }

            appendInfo("等待網路介面就緒", "已關閉偽裝並重載 Wi-Fi，等待 3 秒後讀取硬體原廠 MAC...")
            delay(3000L)

            val refreshed = refreshCurrentMacInternal()
            val sysfsMac = macManager.readSysfsMac { appendShellResult(it) }
            val hardwareMac = sysfsMac ?: refreshed

            if (hardwareMac != null) {
                if (savedOriginal == null) {
                    macManager.overwriteOriginalMac(hardwareMac)
                    originalMac = macManager.getOriginalMac()
                    appendSuccess("已自動補回原廠 MAC 備份", "已從系統還原並儲存原廠 MAC：$hardwareMac")
                } else if (!hardwareMac.equals(savedOriginal, ignoreCase = true)) {
                    macManager.overwriteOriginalMac(hardwareMac)
                    originalMac = macManager.getOriginalMac()
                    appendInfo(
                        "已自動校準原廠 MAC 紀錄",
                        "偵測到硬體還原後的真實 MAC 為 $hardwareMac（原本備份為 $savedOriginal），已自動更正 original_mac。"
                    )
                }
                appendSuccess("一鍵還原原廠 MAC 完成", "目前 wlan0 實際 MAC：$hardwareMac")
            } else {
                appendError("還原完成但讀取失敗", "請點右上角「重新整理」確認目前 wlan0 MAC。")
            }

            isBusy = false
            busyMessage = ""
        }
    }

    fun recaptureOriginalMac() {
        if (isBusy) return
        if (rootStatus != RootStatus.GRANTED) {
            appendError("權限不足", "需要 Root 權限才能重新抓取原廠 MAC。")
            return
        }
        scope.launch {
            isBusy = true
            busyMessage = "關閉偽裝並重新抓取真原廠 MAC..."
            appendInfo("重新抓取原廠 MAC", "先自動關閉 LSPosed 偽裝並重載 Wi-Fi，確保讀取到硬體真實原廠 MAC...")

            // 先關閉偽裝再重載 Wi-Fi，徹底避免在偽裝狀態下誤抓假 MAC
            macManager.syncHookConfig(spoofMac = null) { appendShellResult(it) }
            macManager.reloadWifiService { appendShellResult(it) }

            delay(3000L)
            val sysfsMac = macManager.readSysfsMac { appendShellResult(it) }
            val current = refreshCurrentMacInternal()
            val hardwareMac = sysfsMac ?: current

            if (hardwareMac != null && macManager.overwriteOriginalMac(hardwareMac)) {
                originalMac = macManager.getOriginalMac()
                appendSuccess("已更新真原廠 MAC 紀錄", "新的 original_mac = $originalMac")
            } else {
                appendError("抓取失敗", "無法從系統取得有效原廠 MAC 位址，請確認 Wi-Fi 已開啟後再試。")
            }
            isBusy = false
            busyMessage = ""
        }
    }

    fun clearOriginalMacRecord() {
        if (isBusy) return
        macManager.clearOriginalMac()
        originalMac = null
        appendInfo("已重設原廠 MAC 紀錄", "SharedPreferences 中的 original_mac 已清除，重新整理或重啟 App 時將重新自動備份。")
    }

    fun clearLogs() {
        logs.clear()
    }

    fun formatAllLogs(): String {
        return logs.joinToString(separator = "\n\n") { entry ->
            buildString {
                append("[${entry.timestamp}] ${entry.title}")
                if (!entry.detail.isNullOrBlank()) {
                    append("\n")
                    append(entry.detail)
                }
            }
        }
    }

    private fun executeMacChangeFlow(
        targetMac: String,
        enableHookSpoof: Boolean,
        actionName: String
    ) {
        if (rootStatus != RootStatus.GRANTED) {
            appendError("權限不足", "尚未取得 Root 權限，無法執行 $actionName。")
            return
        }
        scope.launch {
            isBusy = true
            busyMessage = "正在執行 $actionName..."
            appendInfo(actionName, "目標 MAC：$targetMac（LSPosed 偽裝：${if (enableHookSpoof) "開啟" else "關閉還原"}）")

            // 1) 同步設定至 /data/system/mac_changer_target.conf 與 SharedPreferences
            val synced = macManager.syncHookConfig(
                spoofMac = if (enableHookSpoof) targetMac else null
            ) { res ->
                appendShellResult(res)
            }
            if (!synced) {
                appendError("同步 Hook 設定失敗", "寫入 ${XposedBridgeStatus.HOOK_CONFIG_PATH} 失敗。")
            }

            // 2) 執行 Wi-Fi 重載與 ip link 流程
            val success = macManager.applyMacAddress(targetMac) { res ->
                appendShellResult(res)
            }

            if (success) {
                appendInfo("等待網路介面就緒", "指令已送出，等待 3 秒讓 Wi-Fi HAL 套用 MAC 後刷新狀態...")
            } else {
                appendError("設定指令回傳錯誤", "ip link set wlan0 address 執行失敗，仍將等待 3 秒並檢查 LSPosed Hook 結果。")
            }

            delay(3000L)
            val refreshed = refreshCurrentMacInternal()
            val hookLog = macManager.readHookStatusFile()
            if (!hookLog.isNullOrBlank()) {
                val tail = hookLog.lines().takeLast(8).joinToString("\n")
                appendInfo("LSPosed system_server 最近攔截紀錄", tail)
            }

            if (refreshed != null && refreshed.equals(targetMac, ignoreCase = true)) {
                appendSuccess("$actionName 成功", "目前 wlan0 實際 MAC 已更新為 $refreshed")
            } else if (refreshed != null) {
                val hint = if (lspStatus != LspStatus.ACTIVE_HOOKED) {
                    "請確認已在 LSPosed 啟用本模組、勾選「系統框架 (android)」與本 App，並重新開機一次。"
                } else {
                    "請點上方「Hook 紀錄」或「複製」查看 system_server 攔截細節。"
                }
                appendError("$actionName 未生效", "目前讀到的 wlan0 MAC 仍為 $refreshed。$hint")
            }

            isBusy = false
            busyMessage = ""
        }
    }

    private suspend fun checkLsposedStatusInternal(verbose: Boolean) {
        val selfActive = XposedBridgeStatus.isModuleActive()
        val hookLog = macManager.readHookStatusFile()
        val wifiHookReady = hookLog != null && hookLog.contains("READY: Hooked")

        lspStatus = when {
            wifiHookReady -> LspStatus.ACTIVE_HOOKED
            selfActive || hookLog != null -> LspStatus.ACTIVE_NO_WIFI_HOOK
            else -> LspStatus.INACTIVE
        }

        if (verbose) {
            when (lspStatus) {
                LspStatus.ACTIVE_HOOKED -> {
                    appendSuccess("LSPosed Wi-Fi Hook 已就緒", hookLog ?: "system_server 已掛載")
                }
                LspStatus.ACTIVE_NO_WIFI_HOOK -> {
                    appendInfo(
                        "LSPosed 模組已載入（尚未偵測到 service-wifi 就緒）",
                        hookLog ?: "請確認在 LSPosed 作用域已勾選「系統框架 (android)」並重新開機一次。"
                    )
                }
                else -> {
                    appendInfo(
                        "LSPosed 模組尚未啟用",
                        "若要於 Android 13 / MIUI 14 生效，請在 LSPosed 啟用「Wi-Fi MAC 修改器」，勾選「系統框架 (android)」與本 App，並重開機一次。"
                    )
                }
            }
        }
    }

    private suspend fun refreshCurrentMacInternal(): String? {
        val mac = macManager.readCurrentMac { appendShellResult(it) }
        currentMac = mac
        if (mac != null) {
            appendInfo("目前 wlan0 實際 MAC", mac)
        } else {
            appendError("讀取 wlan0 失敗", "無法自 ip link show wlan0 解析 link/ether 位址。")
        }
        return mac
    }

    private fun appendShellResult(result: ShellResult) {
        val details = buildString {
            append("exitCode=${result.exitCode}")
            if (result.stdout.isNotBlank()) {
                append("\nstdout: ${result.stdout}")
            }
            if (result.stderr.isNotBlank()) {
                append("\nstderr: ${result.stderr}")
            }
        }
        logs.add(
            ConsoleLogEntry(
                id = nextLogId++,
                timestamp = now(),
                level = if (result.isSuccess) LogLevel.SUCCESS else LogLevel.ERROR,
                title = "# ${result.command}",
                detail = details
            )
        )
    }

    private fun appendInfo(title: String, detail: String) {
        logs.add(ConsoleLogEntry(nextLogId++, now(), LogLevel.INFO, title, detail))
    }

    private fun appendSuccess(title: String, detail: String) {
        logs.add(ConsoleLogEntry(nextLogId++, now(), LogLevel.SUCCESS, title, detail))
    }

    private fun appendError(title: String, detail: String) {
        logs.add(ConsoleLogEntry(nextLogId++, now(), LogLevel.ERROR, title, detail))
    }

    private fun now(): String = timeFormat.format(Date())
}
