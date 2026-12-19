# Wi-Fi MAC 修改器 (`change-my-mac`)

一個極簡、單頁式的 Android **Root + LSPosed（Xposed API 82）** 工具 App，使用 Kotlin + Jetpack Compose 開發，專門用於**一鍵修改與還原 `wlan0` 的 Wi-Fi MAC 位址**，並解決 Android 12–15（含高通晶片 / MIUI 14 / HyperOS）執行 `ip link` 後隨即被系統框架洗回原廠 MAC 的問題。

> 本專案完全離線運作，未宣告任何網路權限（`INTERNET`），也不會改寫 `/persist/wlan_mac.bin` 等底層硬體分區；關閉模組或一鍵還原即可恢復原廠硬體 MAC。

<p align="center">
  <img src="docs/screenshot.jpg" width="320" alt="Wi-Fi MAC 修改器畫面截圖" />
</p>

---

## 功能特色

- **Root + LSPosed 一體化架構**：
  - 內建 `su -c` 指令執行器，支援 **Magisk / KernelSU / APatch**。
  - 內建經典 **Xposed API 82** 模組（相容原版 LSPosed 1.8 / 1.9、JingMatrix、LSPosed_mod，不要求 API 101）。
  - 動態捕捉 Android 12+ Wi-Fi Mainline APEX（`service-wifi.jar`）的獨立 `PathClassLoader`，攔截 `WifiNative`、`WifiVendorHal` 及 `WifiStaIface` HAL 層，只針對 `wlan0` 生效（不影響熱點 `wlan1`/`ap0` 與 Wi-Fi Direct）。
- **切換 / 還原免重開機、重開機後自動維持**：
  - 首次啟用 LSPosed 模組重開機一次後，後續更換目標 MAC 或一鍵還原都不需再重開機。
  - 偽裝狀態會持久保存，重新開機後系統啟動 Wi-Fi 時會自動套用你設定的 MAC，直到按下「一鍵還原原廠 MAC」或停用模組為止。
- **原廠 MAC 自動永久備份與防呆校準**：
  - 首次取得 Root 時自動透過 `/sys/class/net/wlan0/address` 讀取並永久保存 `original_mac`，避免改完重開 App 誤將偽裝位址存成原廠位址。
  - **「一鍵還原原廠 MAC」永遠可按**：即使原廠備份被清空或誤覆寫，一樣會先關閉 LSPosed 偽裝並重載 Wi-Fi，從硬體還原真正的出廠 MAC 並自動校準備份紀錄。
  - **「重新抓取原廠 MAC」自動防呆**：重抓前會自動先關閉偽裝並重載 Wi-Fi，確保永遠讀到真正的硬體原廠 MAC。
- **輸入自動正規化與一鍵隨機生成**：
  - 支援任意大小寫、無分隔（`021A2B3C4D5E`）、連字號（`02-1a-2b-3c-4d-5e`）或空格分隔，自動整理成標準小寫 `xx:xx:xx:xx:xx:xx`，並自動防呆阻擋多播/全 0/廣播位址。
  - 內建 **「隨機」** 按鈕，透過 `SecureRandom` 生成符合 IEEE 802 規範的合法單播本地管理位址（Unicast LAA）。
- **內建 Console Log 與 Hook 診斷**：
  - 即時顯示每條 Root 指令的 `exitCode`、`stdout`、`stderr`，並提供「Hook」紀錄讀取與「複製」全部紀錄按鈕，方便跨機型除錯。

---

## 相容性說明

| 項目 | 支援情況 |
| :--- | :--- |
| **Android 版本** | `minSdk 26` (Android 8.0) – Android 15（已於 POCO F5 Pro / MIUI 14 / Android 13 實測通過） |
| **Root 框架** | Magisk、KernelSU、APatch |
| **Xposed 框架** | LSPosed（經典 Xposed API 82，支援各主流分支） |
| **晶片與機型** | 高通（Qualcomm）、Google Pixel 相容度最高；支援隨機 MAC 的聯發科（MediaTek）與三星機型多數亦適用 |

---

## 使用與 LSPosed 啟用步驟

1. 安裝編譯完成的 APK（或在 Releases 下載）。
2. 打開 **LSPosed 管理器 → 模組 → Wi-Fi MAC 修改器**，開啟模組開關。
3. 確認作用域已勾選：
   - **系統框架（`android`）**
   - **Wi-Fi MAC 修改器（`com.roottools.macchanger`）**
4. **重新開機一次**（讓 `system_server` 載入 `service-wifi` Hook）。
5. 開機後開啟 App，授予 Root 權限，確認上方顯示 **「Root 狀態：已授權」** 與 **「LSPosed：已掛載」**。
6. 將手機對應 Wi-Fi 的隱私設定切為 **「使用裝置 MAC」**（可減少部分系統隨機化干擾）。
7. 輸入目標 MAC（或按 **「隨機」** 生成），點擊 **「一鍵修改 MAC」** 即可完成；需要復原時點擊 **「一鍵還原原廠 MAC」**。

---

## 自行編譯

### 環境需求
- JDK 17 或 JDK 21
- Android SDK（需安裝 `platforms;android-34` 與 `build-tools;34.0.0`）

### 編譯指令

```bash
git clone https://github.com/zihuanfeng520/change-my-mac.git
cd change-my-mac
```

若本機未設定 `ANDROID_HOME`，請在專案根目錄建立 `local.properties` 指向你的 Android SDK 路徑，接著執行：

```bash
# Linux / macOS
./gradlew assembleDebug

# Windows (PowerShell)
.\gradlew.bat assembleDebug
```

編譯完成後的 APK 位於：
```text
app/build/outputs/apk/debug/app-debug.apk
```

---

## 授權與致謝

- 本專案採用 [MIT License](LICENSE) 授權開源。
- 介面向量圖示採用 [Lucide Icons](https://lucide.dev/)（ISC License）。
- 本工具僅供個人網路測試、開發與隱私研究用途，請遵守當地法規與網路使用規範。
