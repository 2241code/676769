package com.guidepulse.smartcane.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class EmergencyContact(
    val name: String,
    val relationship: String,
    val email: String,
    val phone: String = "",
    val enabled: Boolean = true
)

data class SosAlertRecord(
    val timestamp: String,
    val reason: String,
    val summary: String,
    val success: Boolean,
    val lat: Double? = null,
    val lng: Double? = null
)

object CanePrefs {
    private const val PREF_NAME = "guidepulse_cane_prefs"
    private const val KEY_DEVICE_ADDRESS = "ble_device_address"
    private const val KEY_DEVICE_NAME = "ble_device_name"
    private const val KEY_SERVICE_UUID = "service_uuid"
    private const val KEY_SOS_CHAR_UUID = "sos_char_uuid"
    private const val KEY_DEVICE_PREFIX = "device_prefix"
    private const val KEY_SERVICE_ENABLED = "service_enabled"
    private const val KEY_AUTO_SEND_ARMED = "auto_send_armed"
    private const val KEY_VOICE_ENABLED = "voice_enabled"
    private const val KEY_DARK_MODE = "dark_mode"
    private const val KEY_BLE_CONNECTED = "ble_connected"
    private const val KEY_LAST_STATUS = "last_status_text"
    private const val KEY_LAST_BATTERY = "last_battery_pct"
    private const val KEY_LAST_DISTANCE = "last_distance_cm"
    private const val KEY_CONTACTS_JSON = "contacts_json"
    private const val KEY_SOS_HISTORY_JSON = "sos_history_json"
    private const val KEY_LOGS = "event_logs"
    private const val KEY_SEEDED = "seeded_defaults"

    const val DEFAULT_DEVICE_PREFIX = "SmartCane"
    const val DEFAULT_SERVICE_UUID = "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
    const val DEFAULT_SOS_CHAR_UUID = "beb5483e-36e1-4688-b7f5-ea07361b26a8"
    private const val INITIAL_CONTACTS_JSON = "[]"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun ensureSeeded(context: Context) {
        val p = prefs(context)
        if (!p.getBoolean(KEY_SEEDED, false)) {
            p.edit()
                .putString(KEY_SERVICE_UUID, DEFAULT_SERVICE_UUID)
                .putString(KEY_SOS_CHAR_UUID, DEFAULT_SOS_CHAR_UUID)
                .putString(KEY_DEVICE_PREFIX, DEFAULT_DEVICE_PREFIX)
                .putString(KEY_CONTACTS_JSON, INITIAL_CONTACTS_JSON)
                .putBoolean(KEY_AUTO_SEND_ARMED, true)
                .putBoolean(KEY_VOICE_ENABLED, true)
                .putBoolean(KEY_SEEDED, true)
                .apply()
        }
    }

    fun getDeviceAddress(context: Context): String? =
        prefs(context).getString(KEY_DEVICE_ADDRESS, null)

    fun getDeviceName(context: Context): String? =
        prefs(context).getString(KEY_DEVICE_NAME, null)

    fun saveBoundDevice(context: Context, address: String, name: String) {
        prefs(context).edit()
            .putString(KEY_DEVICE_ADDRESS, address)
            .putString(KEY_DEVICE_NAME, name)
            .apply()
    }

    fun getServiceUuid(context: Context): String =
        prefs(context).getString(KEY_SERVICE_UUID, DEFAULT_SERVICE_UUID) ?: DEFAULT_SERVICE_UUID

    fun getSosCharUuid(context: Context): String =
        prefs(context).getString(KEY_SOS_CHAR_UUID, DEFAULT_SOS_CHAR_UUID) ?: DEFAULT_SOS_CHAR_UUID

    fun getDevicePrefix(context: Context): String =
        prefs(context).getString(KEY_DEVICE_PREFIX, DEFAULT_DEVICE_PREFIX) ?: DEFAULT_DEVICE_PREFIX

    fun saveBleConfig(context: Context, prefix: String, serviceUuid: String, sosCharUuid: String) {
        prefs(context).edit()
            .putString(KEY_DEVICE_PREFIX, prefix.trim().ifEmpty { DEFAULT_DEVICE_PREFIX })
            .putString(KEY_SERVICE_UUID, serviceUuid.trim().ifEmpty { DEFAULT_SERVICE_UUID })
            .putString(KEY_SOS_CHAR_UUID, sosCharUuid.trim().ifEmpty { DEFAULT_SOS_CHAR_UUID })
            .apply()
    }

    fun resetBleConfig(context: Context) {
        saveBleConfig(context, DEFAULT_DEVICE_PREFIX, DEFAULT_SERVICE_UUID, DEFAULT_SOS_CHAR_UUID)
    }

    fun isServiceEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SERVICE_ENABLED, false)

    fun setServiceEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SERVICE_ENABLED, enabled).apply()
    }

    fun isAutoSendArmed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_SEND_ARMED, true)

    fun setAutoSendArmed(context: Context, armed: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_SEND_ARMED, armed).apply()
    }

    fun isVoiceEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VOICE_ENABLED, true)

    fun setVoiceEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOICE_ENABLED, enabled).apply()
    }

    fun isDarkMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DARK_MODE, false)

    fun setDarkMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DARK_MODE, enabled).apply()
    }

    fun isBleConnected(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BLE_CONNECTED, false)

    fun setBleConnected(context: Context, connected: Boolean) {
        prefs(context).edit().putBoolean(KEY_BLE_CONNECTED, connected).apply()
    }

    fun getLastStatusText(context: Context): String =
        prefs(context).getString(KEY_LAST_STATUS, "背景守護尚未啟動") ?: "背景守護尚未啟動"

    fun setLastStatusText(context: Context, text: String) {
        prefs(context).edit().putString(KEY_LAST_STATUS, text).apply()
    }

    fun getLastBattery(context: Context): Int =
        prefs(context).getInt(KEY_LAST_BATTERY, -1)

    fun getLastDistanceCm(context: Context): Int =
        prefs(context).getInt(KEY_LAST_DISTANCE, -1)

    fun saveTelemetry(context: Context, battery: Int?, distanceCm: Int?) {
        val editor = prefs(context).edit()
        if (battery != null && battery in 0..100) editor.putInt(KEY_LAST_BATTERY, battery)
        if (distanceCm != null && distanceCm in 0..9999) editor.putInt(KEY_LAST_DISTANCE, distanceCm)
        editor.apply()
    }

    fun getContacts(context: Context): List<EmergencyContact> {
        ensureSeeded(context)
        val raw = prefs(context).getString(KEY_CONTACTS_JSON, "[]") ?: "[]"
        val list = mutableListOf<EmergencyContact>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val email = obj.optString("email", "").trim()
                val phone = obj.optString("phone", "").trim()
                if (email.isNotEmpty() || phone.isNotEmpty()) {
                    list.add(
                        EmergencyContact(
                            name = obj.optString("name", "緊急聯絡人"),
                            relationship = obj.optString("relationship", "親友"),
                            email = email,
                            phone = phone,
                            enabled = obj.optBoolean("enabled", true)
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun saveContacts(context: Context, contacts: List<EmergencyContact>) {
        val arr = JSONArray()
        contacts.forEach { c ->
            arr.put(
                JSONObject().apply {
                    put("name", c.name)
                    put("relationship", c.relationship)
                    put("email", c.email)
                    put("phone", c.phone)
                    put("enabled", c.enabled)
                }
            )
        }
        prefs(context).edit().putString(KEY_CONTACTS_JSON, arr.toString()).apply()
    }

    fun appendSosRecord(
        context: Context,
        reason: String,
        summary: String,
        success: Boolean,
        lat: Double?,
        lng: Double?
    ) {
        val ts = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.TAIWAN).format(Date())
        val existing = getSosHistory(context).toMutableList()
        existing.add(0, SosAlertRecord(ts, reason, summary, success, lat, lng))
        val trimmed = existing.take(30)
        val arr = JSONArray()
        trimmed.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("timestamp", r.timestamp)
                    put("reason", r.reason)
                    put("summary", r.summary)
                    put("success", r.success)
                    if (r.lat != null && r.lng != null) {
                        put("lat", r.lat)
                        put("lng", r.lng)
                    }
                }
            )
        }
        prefs(context).edit().putString(KEY_SOS_HISTORY_JSON, arr.toString()).apply()
    }

    fun getSosHistory(context: Context): List<SosAlertRecord> {
        val raw = prefs(context).getString(KEY_SOS_HISTORY_JSON, "[]") ?: "[]"
        val list = mutableListOf<SosAlertRecord>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val hasLoc = obj.has("lat") && obj.has("lng")
                list.add(
                    SosAlertRecord(
                        timestamp = obj.optString("timestamp", ""),
                        reason = obj.optString("reason", "SOS 警報"),
                        summary = obj.optString("summary", ""),
                        success = obj.optBoolean("success", false),
                        lat = if (hasLoc) obj.optDouble("lat") else null,
                        lng = if (hasLoc) obj.optDouble("lng") else null
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun clearSosHistory(context: Context) {
        prefs(context).edit()
            .putString(KEY_SOS_HISTORY_JSON, "[]")
            .putString(KEY_LOGS, "尚無事件紀錄")
            .apply()
    }

    fun appendLog(context: Context, message: String) {
        val ts = SimpleDateFormat("MM-dd HH:mm:ss", Locale.TAIWAN).format(Date())
        val prev = prefs(context).getString(KEY_LOGS, "") ?: ""
        val cleanedPrev = if (prev == "尚無事件紀錄") "" else prev
        val lines = ("[$ts] $message\n$cleanedPrev")
            .lines()
            .filter { it.isNotBlank() }
            .take(30)
            .joinToString("\n")
        prefs(context).edit().putString(KEY_LOGS, lines).apply()
    }

    fun getLogs(context: Context): String =
        prefs(context).getString(KEY_LOGS, "尚無事件紀錄") ?: "尚無事件紀錄"
}
