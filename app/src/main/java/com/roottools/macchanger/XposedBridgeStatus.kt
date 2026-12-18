package com.roottools.macchanger

/**
 * 存放 App 與 LSPosed Hook 共用的常數，以及供 LSPosed Self-Hook 偵測啟用狀態的方法。
 */
object XposedBridgeStatus {
    const val MODULE_PACKAGE = "com.roottools.macchanger"
    const val PREFS_NAME = "mac_changer_prefs"
    const val KEY_SPOOF_ENABLED = "spoof_enabled"
    const val KEY_SPOOF_MAC = "spoof_mac"

    /**
     * App 透過 su 寫入目標 MAC（或 "OFF"），system_server 內的 Hook 即時讀取，切換免重開機。
     */
    const val HOOK_CONFIG_PATH = "/data/system/mac_changer_target.conf"

    /**
     * system_server 內的 Hook 寫入掛載狀態與最近攔截紀錄，供 App 透過 su 顯示於 Console Log。
     */
    const val HOOK_STATUS_PATH = "/data/system/mac_changer_hook_status.txt"

    /**
     * 預設回傳 false；當 LSPosed 已啟用並勾選本 App 時，WifiMacHookEntry 會將此方法 Hook 為回傳 true。
     */
    @JvmStatic
    fun isModuleActive(): Boolean = false
}
