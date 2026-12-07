package com.guidepulse.smartcane

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.guidepulse.smartcane.data.CanePrefs
import com.guidepulse.smartcane.data.EmergencyContact
import com.guidepulse.smartcane.databinding.ActivityMainBinding
import com.guidepulse.smartcane.databinding.ItemContactCardBinding
import com.guidepulse.smartcane.databinding.ItemSosLogCardBinding
import com.guidepulse.smartcane.service.BleSosForegroundService
import com.guidepulse.smartcane.service.GmailSosSender
import com.guidepulse.smartcane.service.LocationHelper
import com.guidepulse.smartcane.service.SmsSosSender
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var googleSignInClient: GoogleSignInClient
    private val scanHandler = Handler(Looper.getMainLooper())
    private var isScanning = false
    private val foundDevices = linkedMapOf<String, String>()
    private var lastLocation: Location? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val denied = results.filterValues { !it }.keys
        if (denied.isNotEmpty()) {
            Toast.makeText(this, "部分權限未授予，可能影響藍牙、定位或簡訊功能", Toast.LENGTH_LONG).show()
        }
        refreshLocation()
        refreshUi()
    }

    private val googleSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            CanePrefs.appendLog(this, "已完成 Google 登入：${account.email}")
            Toast.makeText(this, "登入成功：${account.email}", Toast.LENGTH_SHORT).show()
        } catch (e: ApiException) {
            Toast.makeText(
                this,
                "Google 登入失敗 (code=${e.statusCode})，請確認已在 Google Cloud 設定 SHA-1",
                Toast.LENGTH_LONG
            ).show()
        }
        refreshUi()
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BleSosForegroundService.BROADCAST_STATUS) {
                refreshUi()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        CanePrefs.ensureSeeded(this)
        AppCompatDelegate.setDefaultNightMode(
            if (CanePrefs.isDarkMode(this)) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )

        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(GmailSosSender.GMAIL_SEND_SCOPE))
            .build()
        googleSignInClient = GoogleSignIn.getClient(this, gso)

        loadBleConfigInputs()
        setupNavigation()
        setupClicks()
        requestRuntimePermissions()
        refreshLocation()
        refreshUi()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(BleSosForegroundService.BROADCAST_STATUS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(statusReceiver, filter)
        }
        refreshUi()
    }

    override fun onStop() {
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {
        }
        super.onStop()
    }

    private fun setupNavigation() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            binding.tabMonitor.visibility = if (item.itemId == R.id.nav_monitor) View.VISIBLE else View.GONE
            binding.tabContacts.visibility = if (item.itemId == R.id.nav_contacts) View.VISIBLE else View.GONE
            binding.tabHistory.visibility = if (item.itemId == R.id.nav_history) View.VISIBLE else View.GONE
            binding.tabSettings.visibility = if (item.itemId == R.id.nav_settings) View.VISIBLE else View.GONE
            true
        }
        binding.bottomNav.selectedItemId = R.id.nav_monitor
    }

    private fun loadBleConfigInputs() {
        binding.etDevicePrefix.setText(CanePrefs.getDevicePrefix(this))
        binding.etServiceUuid.setText(CanePrefs.getServiceUuid(this))
        binding.etSosCharUuid.setText(CanePrefs.getSosCharUuid(this))
        binding.tvFirmwareSnippet.text = buildEsp32FirmwareSnippet()
    }

    private fun setupClicks() {
        binding.btnToggleVoice.setOnClickListener {
            val next = !CanePrefs.isVoiceEnabled(this)
            CanePrefs.setVoiceEnabled(this, next)
            Toast.makeText(this, if (next) "已開啟語音播報" else "已關閉語音播報", Toast.LENGTH_SHORT).show()
            refreshUi()
        }

        binding.btnToggleTheme.setOnClickListener {
            val next = !CanePrefs.isDarkMode(this)
            CanePrefs.setDarkMode(this, next)
            AppCompatDelegate.setDefaultNightMode(
                if (next) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
        }

        binding.swAutoSendArmed.setOnCheckedChangeListener { _, isChecked ->
            CanePrefs.setAutoSendArmed(this, isChecked)
        }

        binding.btnScanEsp32.setOnClickListener {
            if (ensureBleAndLocationPermissions()) {
                showBleScanDialog()
            }
        }

        binding.btnToggleService.setOnClickListener {
            if (CanePrefs.isServiceEnabled(this)) {
                val stopIntent = Intent(this, BleSosForegroundService::class.java).apply {
                    action = BleSosForegroundService.ACTION_STOP
                }
                startService(stopIntent)
                CanePrefs.setServiceEnabled(this, false)
                CanePrefs.setBleConnected(this, false)
                CanePrefs.setLastStatusText(this, "背景守護已停止")
                refreshUi()
            } else {
                if (!ensureBleAndLocationPermissions()) return@setOnClickListener
                if (CanePrefs.getDeviceAddress(this).isNullOrBlank()) {
                    Toast.makeText(this, "請先掃描並綁定您的 ESP32 導盲杖", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val startIntent = Intent(this, BleSosForegroundService::class.java).apply {
                    action = BleSosForegroundService.ACTION_START
                }
                ContextCompat.startForegroundService(this, startIntent)
                CanePrefs.setServiceEnabled(this, true)
                refreshUi()
            }
        }

        binding.btnHeroSos.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("確認發送緊急 SOS？")
                .setMessage("將立即取得手機 GPS 定位，並向所有啟用中的緊急聯絡人傳送門號簡訊與 Gmail。")
                .setPositiveButton("立即求救") { _, _ ->
                    sendManualSos("手機 App 手動緊急求救")
                }
                .setNegativeButton("取消", null)
                .show()
        }

        binding.cardGpsMetric.setOnClickListener {
            refreshLocation(showToast = true)
        }

        binding.cardContactsMetric.setOnClickListener {
            binding.bottomNav.selectedItemId = R.id.nav_contacts
        }

        binding.btnOpenCurrentMap.setOnClickListener {
            val loc = lastLocation
            if (loc == null) {
                Toast.makeText(this, "尚未取得 GPS 座標，正在重新定位...", Toast.LENGTH_SHORT).show()
                refreshLocation(showToast = true)
            } else {
                openGoogleMaps(loc.latitude, loc.longitude)
            }
        }

        binding.btnRequestBgLocation.setOnClickListener {
            requestRuntimePermissions()
            requestBackgroundLocationAndBatteryExemption()
        }

        binding.btnAddContact.setOnClickListener {
            showContactDialog(editIndex = null)
        }

        binding.btnClearContacts.setOnClickListener {
            if (CanePrefs.getContacts(this).isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("清空全部聯絡人？")
                .setMessage("確定要刪除所有已設定的緊急聯絡人嗎？")
                .setPositiveButton("清空") { _, _ ->
                    CanePrefs.saveContacts(this, emptyList())
                    refreshUi()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        binding.btnClearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("清空通報紀錄？")
                .setMessage("將清除所有 SOS 通報紀錄與藍牙系統日誌。")
                .setPositiveButton("清空") { _, _ ->
                    CanePrefs.clearSosHistory(this)
                    refreshUi()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        binding.btnGoogleSignIn.setOnClickListener {
            googleSignInLauncher.launch(googleSignInClient.signInIntent)
        }

        binding.btnGoogleSignOut.setOnClickListener {
            googleSignInClient.signOut().addOnCompleteListener {
                Toast.makeText(this, "已登出 Google 帳號", Toast.LENGTH_SHORT).show()
                refreshUi()
            }
        }

        binding.btnSaveUuid.setOnClickListener {
            val prefix = binding.etDevicePrefix.text?.toString().orEmpty()
            val svc = binding.etServiceUuid.text?.toString().orEmpty()
            val chr = binding.etSosCharUuid.text?.toString().orEmpty()
            CanePrefs.saveBleConfig(this, prefix, svc, chr)
            binding.tvFirmwareSnippet.text = buildEsp32FirmwareSnippet()
            Toast.makeText(this, "已儲存 ESP32 藍牙設定", Toast.LENGTH_SHORT).show()
        }

        binding.btnResetUuid.setOnClickListener {
            CanePrefs.resetBleConfig(this)
            loadBleConfigInputs()
            Toast.makeText(this, "已恢復預設 UUID", Toast.LENGTH_SHORT).show()
        }

        binding.btnTestSosEmail.setOnClickListener {
            sendManualSos("Android App 手動測試警報")
        }

        binding.btnCopyFirmware.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ESP32 Firmware", buildEsp32FirmwareSnippet()))
            Toast.makeText(this, "已複製 ESP32 韌體程式碼", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendManualSos(reason: String) {
        Toast.makeText(this, "正在取得定位並發送求救通知...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val loc = LocationHelper.getBestLocation(this@MainActivity)
            if (loc != null) lastLocation = loc
            val contacts = CanePrefs.getContacts(this@MainActivity)

            val smsRes = SmsSosSender.sendSosSms(
                context = this@MainActivity,
                contacts = contacts,
                location = loc,
                sosReason = reason
            )
            val gmailRes = GmailSosSender.sendSosEmail(
                context = this@MainActivity,
                contacts = contacts,
                location = loc,
                sosReason = reason
            )
            val msg = buildString {
                append(smsRes.fold({ "簡訊成功($it 位)" }, { "簡訊未送出(${it.message})" }))
                append(" / ")
                append(gmailRes.fold({ "Gmail 已寄出" }, { "Gmail 未寄出(${it.message})" }))
            }
            val anySuccess = smsRes.isSuccess || gmailRes.isSuccess
            CanePrefs.appendSosRecord(
                context = this@MainActivity,
                reason = reason,
                summary = msg,
                success = anySuccess,
                lat = loc?.latitude,
                lng = loc?.longitude
            )
            CanePrefs.appendLog(this@MainActivity, "$reason：$msg")
            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            refreshUi()
        }
    }

    private fun refreshLocation(showToast: Boolean = false) {
        if (!LocationHelper.hasFineOrCoarseLocation(this)) return
        lifecycleScope.launch {
            val loc = LocationHelper.getBestLocation(this@MainActivity)
            if (loc != null) {
                lastLocation = loc
                if (showToast) {
                    Toast.makeText(this@MainActivity, "已更新最新 GPS 座標", Toast.LENGTH_SHORT).show()
                }
            } else if (showToast) {
                Toast.makeText(this@MainActivity, "暫時無法取得 GPS 定位", Toast.LENGTH_SHORT).show()
            }
            refreshUi()
        }
    }

    private fun openGoogleMaps(lat: Double, lng: Double) {
        val latStr = String.format(Locale.US, "%.6f", lat)
        val lngStr = String.format(Locale.US, "%.6f", lng)
        val uri = Uri.parse("https://maps.google.com/?q=$latStr,$lngStr")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            Toast.makeText(this, "無法開啟地圖應用程式", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshUi() {
        // Header toggles
        binding.btnToggleVoice.text = if (CanePrefs.isVoiceEnabled(this)) "語音開" else "語音關"
        binding.btnToggleTheme.text = if (CanePrefs.isDarkMode(this)) "淺色" else "深色"

        // Monitor status card
        val running = CanePrefs.isServiceEnabled(this)
        val connected = CanePrefs.isBleConnected(this)
        binding.btnToggleService.text = if (running) "停止背景守護" else "啟動背景守護"
        binding.tvBleStatus.text = if (running) CanePrefs.getLastStatusText(this) else "背景守護尚未啟動"

        if (connected) {
            binding.tvBleBadge.text = "● 已連線守護中"
            binding.tvBleBadge.setTextColor(ContextCompat.getColor(this, R.color.emerald_ok))
        } else if (running) {
            binding.tvBleBadge.text = "● 背景等待重連"
            binding.tvBleBadge.setTextColor(ContextCompat.getColor(this, R.color.amber_warn))
        } else {
            binding.tvBleBadge.text = "● 待命中"
            binding.tvBleBadge.setTextColor(ContextCompat.getColor(this, R.color.brand_blue))
        }

        val devName = CanePrefs.getDeviceName(this)
        val devAddr = CanePrefs.getDeviceAddress(this)
        binding.tvBoundDevice.text = if (!devAddr.isNullOrBlank()) {
            "已綁定裝置：${devName ?: "ESP32"} ($devAddr)"
        } else {
            "已綁定裝置：尚未選擇 ESP32"
        }

        binding.swAutoSendArmed.isChecked = CanePrefs.isAutoSendArmed(this)

        // Google account
        val account = GoogleSignIn.getLastSignedInAccount(this)
        binding.tvHeaderAccount.text = account?.email ?: "Gmail 未登入（可純簡訊）"
        binding.tvGoogleAccount.text = if (account != null) {
            "已永久登入：${account.email}（螢幕關閉時背景仍可自動寄信）"
        } else {
            "尚未登入 Google 帳號（若僅用簡訊求救可免登入）"
        }

        // Telemetry 2x2 grid
        val bat = CanePrefs.getLastBattery(this)
        binding.tvMetricBattery.text = if (bat in 0..100) "$bat%" else "--%"
        val dist = CanePrefs.getLastDistanceCm(this)
        binding.tvMetricDistance.text = if (dist >= 0) "$dist cm" else "-- cm"

        val loc = lastLocation
        binding.tvMetricGps.text = if (loc != null) {
            String.format(Locale.US, "%.5f,\n%.5f", loc.latitude, loc.longitude)
        } else {
            "點此取得定位"
        }

        val contacts = CanePrefs.getContacts(this)
        val enabledCount = contacts.count { it.enabled && (it.phone.isNotBlank() || it.email.isNotBlank()) }
        binding.tvMetricContacts.text = "$enabledCount 位"
        binding.tvContactsSubtitle.text = "已啟用 $enabledCount / 共 ${contacts.size} 位聯絡人"

        // Permission checklist
        binding.tvPermissionSummary.text = buildPermissionChecklistText()

        // Interactive Contact Cards
        renderContactCards(contacts)

        // Interactive SOS History Cards
        renderSosHistoryCards()

        // Raw BLE logs
        binding.tvEventLogs.text = CanePrefs.getLogs(this)
    }

    private fun buildPermissionChecklistText(): String {
        val bleOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else true
        val locOk = LocationHelper.hasFineOrCoarseLocation(this)
        val bgLocOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else true
        val smsOk = SmsSosSender.hasSmsPermission(this)
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batOk = pm.isIgnoringBatteryOptimizations(packageName)

        fun mark(ok: Boolean, label: String) = (if (ok) "✓ " else "○ ") + label
        return listOf(
            mark(bleOk, "藍牙連線"),
            mark(locOk, "即時 GPS"),
            mark(bgLocOk, "背景定位"),
            mark(smsOk, "自動簡訊"),
            mark(notifOk, "警報通知"),
            mark(batOk, "不受省電限制")
        ).chunked(3).joinToString("\n") { it.joinToString("　　") }
    }

    private fun renderContactCards(contacts: List<EmergencyContact>) {
        binding.contactsContainer.removeAllViews()
        binding.tvContactsEmpty.visibility = if (contacts.isEmpty()) View.VISIBLE else View.GONE
        binding.btnClearContacts.visibility = if (contacts.isEmpty()) View.GONE else View.VISIBLE

        contacts.forEachIndexed { index, contact ->
            val card = ItemContactCardBinding.inflate(layoutInflater, binding.contactsContainer, false)
            card.tvContactName.text = contact.name
            card.tvContactRelation.text = contact.relationship
            card.tvContactPhone.text = if (contact.phone.isNotBlank()) "手機：${contact.phone}" else "手機：未填寫"
            card.tvContactEmail.text = if (contact.email.isNotBlank()) "Gmail：${contact.email}" else "Gmail：未填寫"
            card.swContactEnabled.isChecked = contact.enabled

            card.swContactEnabled.setOnCheckedChangeListener { _, checked ->
                val list = CanePrefs.getContacts(this).toMutableList()
                if (index in list.indices) {
                    list[index] = list[index].copy(enabled = checked)
                    CanePrefs.saveContacts(this, list)
                    val enabled = list.count { it.enabled && (it.phone.isNotBlank() || it.email.isNotBlank()) }
                    binding.tvMetricContacts.text = "$enabled 位"
                    binding.tvContactsSubtitle.text = "已啟用 $enabled / 共 ${list.size} 位聯絡人"
                }
            }

            card.btnEditContact.setOnClickListener {
                showContactDialog(editIndex = index)
            }

            card.btnDeleteContact.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("刪除聯絡人？")
                    .setMessage("確定要移除「${contact.name}」嗎？")
                    .setPositiveButton("刪除") { _, _ ->
                        val list = CanePrefs.getContacts(this).toMutableList()
                        if (index in list.indices) {
                            list.removeAt(index)
                            CanePrefs.saveContacts(this, list)
                            refreshUi()
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }

            binding.contactsContainer.addView(card.root)
        }
    }

    private fun renderSosHistoryCards() {
        val history = CanePrefs.getSosHistory(this)
        binding.sosHistoryContainer.removeAllViews()
        binding.tvSosHistoryEmpty.visibility = if (history.isEmpty()) View.VISIBLE else View.GONE

        history.forEach { rec ->
            val card = ItemSosLogCardBinding.inflate(layoutInflater, binding.sosHistoryContainer, false)
            card.tvLogBadge.text = if (rec.success) "✓ 已送出" else "! 發送失敗"
            card.tvLogBadge.setTextColor(
                ContextCompat.getColor(this, if (rec.success) R.color.emerald_ok else R.color.sos_red)
            )
            card.tvLogTime.text = rec.timestamp
            card.tvLogReason.text = rec.reason
            card.tvLogSummary.text = rec.summary

            if (rec.lat != null && rec.lng != null) {
                card.btnOpenLogMap.visibility = View.VISIBLE
                card.btnOpenLogMap.setOnClickListener {
                    openGoogleMaps(rec.lat, rec.lng)
                }
            } else {
                card.btnOpenLogMap.visibility = View.GONE
            }

            binding.sosHistoryContainer.addView(card.root)
        }
    }

    private fun buildEsp32FirmwareSnippet(): String {
        val prefix = CanePrefs.getDevicePrefix(this)
        val svc = CanePrefs.getServiceUuid(this)
        val chr = CanePrefs.getSosCharUuid(this)
        return """
            #include <BLEDevice.h>
            #include <BLEServer.h>
            #include <BLEUtils.h>
            #include <BLE2902.h>

            #define DEVICE_NAME "$prefix"
            #define SERVICE_UUID "$svc"
            #define SOS_CHAR_UUID "$chr"
            #define SOS_BUTTON_PIN 0

            BLECharacteristic *pSosChar = nullptr;
            bool deviceConnected = false;

            class ServerCallbacks : public BLEServerCallbacks {
              void onConnect(BLEServer* s) { deviceConnected = true; }
              void onDisconnect(BLEServer* s) {
                deviceConnected = false;
                BLEDevice::startAdvertising();
              }
            };

            void setup() {
              pinMode(SOS_BUTTON_PIN, INPUT_PULLUP);
              BLEDevice::init(DEVICE_NAME);
              BLEServer *pServer = BLEDevice::createServer();
              pServer->setCallbacks(new ServerCallbacks());
              BLEService *pService = pServer->createService(SERVICE_UUID);
              pSosChar = pService->createCharacteristic(
                SOS_CHAR_UUID,
                BLECharacteristic::PROPERTY_NOTIFY | BLECharacteristic::PROPERTY_READ
              );
              pSosChar->addDescriptor(new BLE2902());
              pService->start();
              BLEDevice::getAdvertising()->addServiceUUID(SERVICE_UUID);
              BLEDevice::startAdvertising();
            }

            void loop() {
              if (deviceConnected && digitalRead(SOS_BUTTON_PIN) == LOW) {
                String payload = "{\"sos\":1,\"reason\":\"button\",\"battery\":95,\"distance\":42}";
                pSosChar->setValue(payload.c_str());
                pSosChar->notify();
                delay(3000);
              }
              delay(50);
            }
        """.trimIndent()
    }

    private fun requestRuntimePermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.SEND_SMS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun ensureBleAndLocationPermissions(): Boolean {
        val missing = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (!LocationHelper.hasFineOrCoarseLocation(this)) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
            return false
        }
        return true
    }

    private fun requestBackgroundLocationAndBatteryExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: Exception) {
                    Toast.makeText(this, "請手動到設定 → 應用程式 → GuidePulse → 電池 → 設為「不受限制」", Toast.LENGTH_LONG).show()
                }
            }
        } else {
            Toast.makeText(this, "已設定忽略電池最佳化與背景權限", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("MissingPermission")
    private fun showBleScanDialog() {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        val scanner = adapter?.bluetoothLeScanner
        if (adapter == null || !adapter.isEnabled || scanner == null) {
            Toast.makeText(this, "請先開啟手機藍牙", Toast.LENGTH_SHORT).show()
            return
        }

        foundDevices.clear()
        val items = mutableListOf<String>()
        val addresses = mutableListOf<String>()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val addr = device.address ?: return
                val name = device.name ?: result.scanRecord?.deviceName ?: return
                if (!foundDevices.containsKey(addr)) {
                    foundDevices[addr] = name
                    items.add("$name ($addr)")
                    addresses.add(addr)
                }
            }
        }

        isScanning = true
        scanner.startScan(callback)
        Toast.makeText(this, "正在掃描 4 秒，請確認 ESP32 已開機...", Toast.LENGTH_SHORT).show()

        scanHandler.postDelayed({
            if (isScanning) {
                isScanning = false
                try {
                    scanner.stopScan(callback)
                } catch (_: Exception) {
                }
            }
            if (addresses.isEmpty()) {
                AlertDialog.Builder(this)
                    .setTitle("未找到帶名稱的藍牙裝置")
                    .setMessage("請確認 ESP32 已通電並執行藍牙廣播（預設名稱 ${CanePrefs.getDevicePrefix(this)}）。")
                    .setPositiveButton("確定", null)
                    .show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle("選擇要綁定的 ESP32 導盲杖")
                    .setItems(items.toTypedArray()) { _, which ->
                        val addr = addresses[which]
                        val name = foundDevices[addr] ?: "ESP32"
                        CanePrefs.saveBoundDevice(this, addr, name)
                        CanePrefs.appendLog(this, "已綁定 ESP32：$name ($addr)")
                        refreshUi()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }, 4000L)
    }

    private fun showContactDialog(editIndex: Int?) {
        val existingList = CanePrefs.getContacts(this).toMutableList()
        val editing = if (editIndex != null && editIndex in existingList.indices) existingList[editIndex] else null

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etName = EditText(this).apply {
            hint = "聯絡人姓名（例如：王小明）"
            setText(editing?.name.orEmpty())
        }
        val etRel = EditText(this).apply {
            hint = "關係（例如：家人）"
            setText(editing?.relationship.orEmpty())
        }
        val etPhone = EditText(this).apply {
            hint = "手機號碼（自動傳簡訊，例：0912345678）"
            inputType = InputType.TYPE_CLASS_PHONE
            setText(editing?.phone.orEmpty())
        }
        val etEmail = EditText(this).apply {
            hint = "Gmail 信箱（選填，自動寄信）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setText(editing?.email.orEmpty())
        }
        layout.addView(etName)
        layout.addView(etRel)
        layout.addView(etPhone)
        layout.addView(etEmail)

        AlertDialog.Builder(this)
            .setTitle(if (editing != null) "編輯緊急聯絡人" else "新增緊急聯絡人")
            .setView(layout)
            .setPositiveButton(if (editing != null) "儲存" else "新增") { _, _ ->
                val phone = etPhone.text.toString().trim()
                val email = etEmail.text.toString().trim()
                if (phone.isEmpty() && email.isEmpty()) {
                    Toast.makeText(this, "請至少填寫手機號碼或 Gmail", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val item = EmergencyContact(
                    name = etName.text.toString().trim().ifEmpty { "緊急聯絡人" },
                    relationship = etRel.text.toString().trim().ifEmpty { "親友" },
                    email = email,
                    phone = phone,
                    enabled = editing?.enabled ?: true
                )
                if (editIndex != null && editIndex in existingList.indices) {
                    existingList[editIndex] = item
                } else {
                    existingList.add(0, item)
                }
                CanePrefs.saveContacts(this, existingList)
                refreshUi()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
