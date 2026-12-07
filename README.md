# GuidePulse 智慧導盲杖（Android 原生完整版）

本倉庫為 **GuidePulse 智慧導盲杖** 完整原生 Android（Kotlin + Material 3）專案，畫面與功能完整對應網頁版，並支援 **手機螢幕關閉時背景連線 ESP32、自動傳送含 GPS 連結的緊急簡訊與 Gmail**。

- 預設 ESP32 裝置前綴：`SmartCane`
- 預設 Service UUID：`4fafc201-1fb5-459e-8fcc-c5c9c331914b`
- 預載緊急聯絡人：0 位

## 完整功能一覽
- **即時監控分頁**：藍牙連線狀態燈、大型紅色緊急 SOS 求救按鈕、ESP32 觸發自動發送開關、2×2 即時感測儀表板（電量、障礙物距離、手機 GPS 座標、啟用聯絡人數）、背景權限檢查表。
- **緊急聯絡人分頁**：獨立聯絡人卡片，支援新增、編輯、個別開關啟用、刪除。
- **通報紀錄分頁**：結構化 SOS 歷史卡片（狀態標籤、時間、原因、Google 地圖一鍵定位按鈕）＋ 藍牙系統日誌。
- **ESP32 設定分頁**：Google Gmail 永久登入授權、自訂藍牙名稱與 UUID、恢復預設、發送測試 SOS、內建可一鍵複製的 ESP32 Arduino BLE 參考韌體。
- **外觀與輔助**：自訂圓角 App 頭像、**深色／淺色模式切換**、**中文語音播報（TTS）開關**。
- **鎖屏背景守護**：`ForegroundService`（`connectedDevice | location`）+ `autoConnect = true` + `BootReceiver` 開機自動恢復。

## GitHub Actions 雲端自動編譯 APK
1. 上傳本專案完整目錄（含 `.github/workflows/build-apk.yml`、`app/`、`gradle/`）至 GitHub 倉庫（推薦使用 **GitHub Desktop**，避免網頁單檔上傳壓平目錄）。
2. 點選倉庫上方 **Actions** 分頁，等待 **Build GuidePulse Android APK** 執行完成（約 2～3 分鐘，出現綠色勾勾）。
3. 點進該次執行紀錄，滑至最下方 **Artifacts → `GuidePulse-SmartCane-APK`** 下載並解壓，即可取得 `app-debug.apk`。
4. （選配）若要啟用背景自動寄送 **Gmail**，請從 Actions 紀錄中的 `Print Debug Keystore SHA-1` 複製 `SHA1`，於 Google Cloud Console 建立套件名稱 `com.guidepulse.smartcane` 的 Android OAuth 憑證。僅使用門號簡訊求救可免設定直接使用。

## Android Studio 本機建置
使用 Android Studio 開啟本資料夾，待 Gradle 8.7 同步完成後，點 **Build → Generate App Bundles or APKs → Generate APKs** 即可。

## License
MIT
