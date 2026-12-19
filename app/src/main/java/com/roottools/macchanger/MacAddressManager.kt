package com.roottools.macchanger

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import java.security.SecureRandom
import java.util.Locale

sealed class MacValidationResult {
    data class Valid(val normalized: String) : MacValidationResult()
    data class Invalid(val reason: String) : MacValidationResult()
}

/**
 * 管理 wlan0 MAC 正規化、驗證、隨機生成、解析、SharedPreferences 原廠備份、LSPosed Hook 設定同步與修改/還原指令流程。
 */
class MacAddressManager(context: Context) {

    companion object {
        const val DEFAULT_TARGET_MAC = "02:1a:2b:3c:4d:5e"
        private const val KEY_ORIGINAL_MAC = "original_mac"

        private val ALLOWED_INPUT_CHARS = Regex("^[0-9a-fA-F:\\-\\s]+$")
        private val SEPARATOR_REGEX = Regex("[:\\-\\s]")
        private val STRICT_MAC_REGEX = Regex("^([0-9a-f]{2}:){5}[0-9a-f]{2}$")
        private val LINK_ETHER_REGEX = Regex("link/ether\\s+([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})")
        private val secureRandom = SecureRandom()

        /**
         * 寬容解析各種常見 MAC 輸入格式（大小寫、無冒號、連字號 `-`、空格分隔）並正規化為小寫 `xx:xx:xx:xx:xx:xx`。
         * 同時檢查是否為有效的單播（Unicast）且非全 0 / 全 F 的合法位址。
         */
        fun validateAndNormalize(raw: String): MacValidationResult {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                return MacValidationResult.Invalid("請輸入 12 碼十六進位 MAC 位址（支援冒號、-、空格或無分隔）")
            }
            if (!ALLOWED_INPUT_CHARS.matches(trimmed)) {
                return MacValidationResult.Invalid("包含無效字元：僅允許 0-9、a-f 及 : / - / 空格")
            }
            val hexOnly = trimmed.replace(SEPARATOR_REGEX, "").lowercase(Locale.US)
            if (hexOnly.length != 12) {
                return MacValidationResult.Invalid("需要 12 碼十六進位（目前 ${hexOnly.length} 碼）")
            }
            if (hexOnly == "000000000000" || hexOnly == "ffffffffffff") {
                return MacValidationResult.Invalid("不可使用全 0 或廣播 MAC 位址")
            }
            val firstByte = hexOnly.substring(0, 2).toInt(16)
            if ((firstByte and 0x01) != 0) {
                return MacValidationResult.Invalid("第 1 組位元組不可為奇數（多播位址會被網卡拒絕）")
            }
            val normalized = hexOnly.chunked(2).joinToString(":")
            return MacValidationResult.Valid(normalized)
        }

        fun normalizeMacOrNull(raw: String): String? {
            return (validateAndNormalize(raw) as? MacValidationResult.Valid)?.normalized
        }

        fun isValidMac(mac: String): Boolean = normalizeMacOrNull(mac) != null

        fun normalizeMac(mac: String): String = normalizeMacOrNull(mac) ?: mac.trim().lowercase(Locale.US)

        /**
         * 產生符合 IEEE 802 規範的合理本地管理單播（Unicast LAA）MAC 位址：
         * 第 1 位元組 bit0 = 0（單播，確保網卡與驅動接受）、bit1 = 1（本地管理位址，不與實機 OUI 衝突）。
         */
        fun generateRandomValidMac(): String {
            val bytes = ByteArray(6)
            do {
                secureRandom.nextBytes(bytes)
                bytes[0] = ((bytes[0].toInt() and 0xFC) or 0x02).toByte()
            } while (bytes.all { it.toInt() == 0 })
            return bytes.joinToString(":") { b ->
                String.format(Locale.US, "%02x", b.toInt() and 0xFF)
            }
        }

        fun parseMacFromIpLink(output: String): String? {
            return LINK_ETHER_REGEX.find(output)?.groupValues?.getOrNull(1)?.lowercase(Locale.US)
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("WorldReadableFiles")
    private val prefs: SharedPreferences = try {
        context.applicationContext.getSharedPreferences(
            XposedBridgeStatus.PREFS_NAME,
            Context.MODE_WORLD_READABLE
        )
    } catch (_: SecurityException) {
        context.applicationContext.getSharedPreferences(
            XposedBridgeStatus.PREFS_NAME,
            Context.MODE_PRIVATE
        )
    }

    fun getOriginalMac(): String? {
        return prefs.getString(KEY_ORIGINAL_MAC, null)?.takeIf { it.isNotBlank() }
    }

    /**
     * 僅當 SharedPreferences 尚未存過 original_mac 時才寫入，避免誤將修改後的 MAC 覆寫成原廠位址。
     */
    fun saveOriginalMacIfAbsent(mac: String): Boolean {
        val normalized = normalizeMacOrNull(mac) ?: return false
        if (prefs.contains(KEY_ORIGINAL_MAC) && !prefs.getString(KEY_ORIGINAL_MAC, null).isNullOrBlank()) {
            return false
        }
        prefs.edit().putString(KEY_ORIGINAL_MAC, normalized).apply()
        return true
    }

    /**
     * 手動覆寫原廠 MAC 紀錄（供使用者手動重新抓取時呼叫）。
     */
    fun overwriteOriginalMac(mac: String): Boolean {
        val normalized = normalizeMacOrNull(mac) ?: return false
        prefs.edit().putString(KEY_ORIGINAL_MAC, normalized).apply()
        return true
    }

    /**
     * 清除已保存的原廠 MAC 紀錄。
     */
    fun clearOriginalMac() {
        prefs.edit().remove(KEY_ORIGINAL_MAC).apply()
    }

    /**
     * 同步偽裝目標 MAC 給 system_server 內的 LSPosed Hook。
     * 傳入有效 MAC 表示啟用偽裝；傳入 null 表示關閉偽裝（還原原廠 MAC）。
     */
    suspend fun syncHookConfig(
        spoofMac: String?,
        onCommandExecuted: (ShellResult) -> Unit
    ): Boolean {
        val payload = if (spoofMac != null) {
            val normalized = normalizeMacOrNull(spoofMac)
                ?: throw IllegalArgumentException("無效的 MAC 位址格式：$spoofMac")
            require(STRICT_MAC_REGEX.matches(normalized))
            prefs.edit()
                .putBoolean(XposedBridgeStatus.KEY_SPOOF_ENABLED, true)
                .putString(XposedBridgeStatus.KEY_SPOOF_MAC, normalized)
                .apply()
            normalized
        } else {
            prefs.edit()
                .putBoolean(XposedBridgeStatus.KEY_SPOOF_ENABLED, false)
                .remove(XposedBridgeStatus.KEY_SPOOF_MAC)
                .apply()
            "OFF"
        }

        val path = XposedBridgeStatus.HOOK_CONFIG_PATH
        val cmd = "printf '%s\\n' '$payload' > $path && " +
            "chmod 644 $path && " +
            "chown system:system $path && " +
            "(chcon u:object_r:system_data_file:s0 $path 2>/dev/null || true)"
        val result = RootShellExecutor.execute(cmd)
        onCommandExecuted(result)
        return result.isSuccess
    }

    /**
     * 讀取 system_server 內 LSPosed Hook 寫出的狀態與最近攔截紀錄。
     */
    suspend fun readHookStatusFile(): String? {
        val result = RootShellExecutor.execute(
            "cat ${XposedBridgeStatus.HOOK_STATUS_PATH} 2>/dev/null"
        )
        return result.stdout.takeIf { result.isSuccess && it.isNotBlank() }
    }

    /**
     * 透過 `ip link show wlan0` 解析 `link/ether` 後面的目前實際 MAC。
     */
    suspend fun readCurrentMac(onCommandExecuted: (ShellResult) -> Unit): String? {
        val result = RootShellExecutor.execute("ip link show wlan0")
        onCommandExecuted(result)
        if (!result.isSuccess) return null
        return parseMacFromIpLink(result.stdout)
    }

    /**
     * 透過 `cat /sys/class/net/wlan0/address` 讀取系統紀錄的 wlan0 MAC（用於首次原廠備份與手動重抓）。
     */
    suspend fun readSysfsMac(onCommandExecuted: (ShellResult) -> Unit): String? {
        val result = RootShellExecutor.execute("cat /sys/class/net/wlan0/address")
        onCommandExecuted(result)
        if (!result.isSuccess) return null
        return normalizeMacOrNull(result.stdout)
    }

    /**
     * 僅重新開關 Wi-Fi 服務（不寫入自訂 MAC），讓底層驅動與 HAL 載入硬體原廠 MAC。
     */
    suspend fun reloadWifiService(onCommandExecuted: (ShellResult) -> Unit) {
        val commands = listOf(
            "svc wifi disable",
            "sleep 1",
            "svc wifi enable"
        )
        for (cmd in commands) {
            val res = RootShellExecutor.execute(cmd)
            onCommandExecuted(res)
        }
    }

    /**
     * 依序執行 Wi-Fi 關閉 -> 停用 wlan0 -> 寫入 MAC -> 啟用 wlan0 -> 開啟 Wi-Fi。
     * 搭配 LSPosed Hook 時，svc wifi enable 會觸發 service-wifi 透過底層 HAL 正式套用目標 MAC。
     */
    suspend fun applyMacAddress(
        targetMac: String,
        onCommandExecuted: (ShellResult) -> Unit
    ): Boolean {
        val normalized = normalizeMacOrNull(targetMac)
            ?: throw IllegalArgumentException("無效的 MAC 位址格式：$targetMac")
        require(STRICT_MAC_REGEX.matches(normalized))

        val commands = listOf(
            "svc wifi disable",
            "sleep 1",
            "ip link set wlan0 down",
            "ip link set wlan0 address $normalized",
            "ip link set wlan0 up",
            "svc wifi enable"
        )

        var setAddressSuccess = true
        for (cmd in commands) {
            val res = RootShellExecutor.execute(cmd)
            onCommandExecuted(res)
            if (cmd.startsWith("ip link set wlan0 address") && !res.isSuccess) {
                setAddressSuccess = false
            }
        }
        return setAddressSuccess
    }
}
