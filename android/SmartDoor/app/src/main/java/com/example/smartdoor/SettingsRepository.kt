package com.example.smartdoor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("smart_door_settings", Context.MODE_PRIVATE)

    init {
        // The physical button, LED and buzzer are now part of the core device controls.
        if (!prefs.getBoolean("physicalControlsV2", false)) {
            prefs.edit().putBoolean("buttonInstalled", true).putBoolean("buttonEnabled", true)
                .putBoolean("ledInstalled", true).putBoolean("ledEnabled", true)
                .putBoolean("buzzerInstalled", true).putBoolean("buzzerEnabled", true)
                .putBoolean("physicalControlsV2", true).apply()
        }
    }

    fun load(): DoorSettings = DoorSettings(
        autoOpen = prefs.getBoolean("autoOpen", false),
        calibrated = prefs.getBoolean("calibrated", false),
        threshold = prefs.getInt("threshold", -65),
        sampleCount = prefs.getInt("sampleCount", 8),
        holdMs = prefs.getInt("holdMs", 2000),
        hysteresis = prefs.getInt("hysteresis", 10),
        cooldownMs = prefs.getInt("cooldownMs", 15000),
        quietHours = prefs.getBoolean("quietHours", false),
        activeStartMinutes = prefs.getInt("activeStartMinutes", 420),
        activeEndMinutes = prefs.getInt("activeEndMinutes", 1380),
        simpleMode = prefs.getBoolean("simpleMode", false),
        restAngle = prefs.getInt("restAngle", 20),
        openAngle = prefs.getInt("openAngle", 90),
        reverseServo = prefs.getBoolean("reverseServo", false),
        servoDelayMs = prefs.getInt("servoDelayMs", 20),
        pressTimeMs = prefs.getInt("pressTimeMs", 1000),
        safetyCheck = prefs.getBoolean("safetyCheck", false),
        safetyNearCm = prefs.getInt("safetyNearCm", 80),
        safetyResponseSeconds = prefs.getInt("safetyResponseSeconds", 30),
        quickMode = prefs.getString("quickMode", "기본") ?: "기본",
        virtualSignal = prefs.getBoolean("virtualSignal", false),
        virtualRssi = prefs.getInt("virtualRssi", -90),
        virtualActuator = prefs.getBoolean("virtualActuator", false),
        autoReconnect = prefs.getBoolean("autoReconnect", true),
        servoInstalled = prefs.getBoolean("servoInstalled", true),
        ultrasonicInstalled = prefs.getBoolean("ultrasonicInstalled", false),
        buttonInstalled = prefs.getBoolean("buttonInstalled", false),
        ledInstalled = prefs.getBoolean("ledInstalled", false),
        buzzerInstalled = prefs.getBoolean("buzzerInstalled", false),
        servoEnabled = prefs.getBoolean("servoEnabled", true),
        ultrasonicEnabled = prefs.getBoolean("ultrasonicEnabled", false),
        buttonEnabled = prefs.getBoolean("buttonEnabled", false),
        ledEnabled = prefs.getBoolean("ledEnabled", false),
        buzzerEnabled = prefs.getBoolean("buzzerEnabled", false),
        ultrasonicPeriodMs = prefs.getInt("ultrasonicPeriodMs", 200),
        ultrasonicFilter = prefs.getInt("ultrasonicFilter", 1),
        ledHoldMs = prefs.getInt("ledHoldMs", 2000),
        buzzerQuiet = prefs.getBoolean("buzzerQuiet", false),
        buzzerFeedback = prefs.getBoolean("buzzerFeedback", true)
    )

    fun save(s: DoorSettings) {
        prefs.edit()
            .putBoolean("autoOpen", s.autoOpen)
            .putBoolean("calibrated", s.calibrated)
            .putInt("threshold", s.threshold)
            .putInt("sampleCount", s.sampleCount)
            .putInt("holdMs", s.holdMs)
            .putInt("hysteresis", s.hysteresis)
            .putInt("cooldownMs", s.cooldownMs)
            .putBoolean("quietHours", s.quietHours)
            .putInt("activeStartMinutes", s.activeStartMinutes)
            .putInt("activeEndMinutes", s.activeEndMinutes)
            .putBoolean("simpleMode", s.simpleMode)
            .putInt("restAngle", s.restAngle)
            .putInt("openAngle", s.openAngle)
            .putBoolean("reverseServo", s.reverseServo)
            .putInt("servoDelayMs", s.servoDelayMs)
            .putInt("pressTimeMs", s.pressTimeMs)
            .putBoolean("safetyCheck", s.safetyCheck)
            .putInt("safetyNearCm", s.safetyNearCm)
            .putInt("safetyResponseSeconds", s.safetyResponseSeconds)
            .putString("quickMode", s.quickMode)
            .putBoolean("virtualSignal", s.virtualSignal)
            .putInt("virtualRssi", s.virtualRssi)
            .putBoolean("virtualActuator", s.virtualActuator)
            .putBoolean("autoReconnect", s.autoReconnect)
            .putBoolean("servoInstalled", s.servoInstalled)
            .putBoolean("ultrasonicInstalled", s.ultrasonicInstalled)
            .putBoolean("buttonInstalled", s.buttonInstalled)
            .putBoolean("ledInstalled", s.ledInstalled)
            .putBoolean("buzzerInstalled", s.buzzerInstalled)
            .putBoolean("servoEnabled", s.servoEnabled)
            .putBoolean("ultrasonicEnabled", s.ultrasonicEnabled)
            .putBoolean("buttonEnabled", s.buttonEnabled)
            .putBoolean("ledEnabled", s.ledEnabled)
            .putBoolean("buzzerEnabled", s.buzzerEnabled)
            .putInt("ultrasonicPeriodMs", s.ultrasonicPeriodMs)
            .putInt("ultrasonicFilter", s.ultrasonicFilter)
            .putInt("ledHoldMs", s.ledHoldMs)
            .putBoolean("buzzerQuiet", s.buzzerQuiet)
            .putBoolean("buzzerFeedback", s.buzzerFeedback)
            .apply()
    }

    fun logs(): List<DoorLog> = try {
        val data = JSONArray(prefs.getString("logs", "[]"))
        (0 until data.length()).map { index ->
            val entry = data.getJSONObject(index)
            DoorLog(entry.getString("time"), entry.getString("message"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun addLog(message: String): List<DoorLog> {
        val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
        val all = (listOf(DoorLog(timestamp, message)) + logs()).take(100)
        val array = JSONArray()
        all.forEach { array.put(JSONObject().put("time", it.time).put("message", it.message)) }
        prefs.edit().putString("logs", array.toString()).apply()
        return all
    }
}
