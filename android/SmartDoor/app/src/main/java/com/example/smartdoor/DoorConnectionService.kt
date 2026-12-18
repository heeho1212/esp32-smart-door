package com.example.smartdoor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import java.time.LocalTime
import java.util.ArrayDeque

/** Keeps BLE/RSSI active after the screen is closed while auto connection is enabled. */
class DoorConnectionService : Service() {
    private lateinit var ble: BleManager
    private lateinit var repository: SettingsRepository
    private val samples = ArrayDeque<Int>()
    private var strongSince: Long? = null
    private var rearmed = true
    private var lastOpenAt = 0L

    override fun onCreate() {
        super.onCreate()
        repository = SettingsRepository(this)
        DoorSession.attach(this)
        ble = DoorSession.manager(this)
        val channel = NotificationChannel("door_connection", "Smart Door 연결",
            NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        startForeground(71, Notification.Builder(this, "door_connection")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Smart Door 연결 유지")
            .setContentText("기기 연결과 자동 열림을 확인하고 있어요")
            .setOngoing(true)
            .build())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val settings = repository.load()
        ble.autoReconnect = settings.autoReconnect
        ble.resume()
        val registered = getSharedPreferences("smart_door_settings", MODE_PRIVATE)
            .getBoolean("registeredDevice", false)
        if (registered && settings.autoReconnect && !DoorSession.state.connected)
            ble.connect()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        DoorSession.detach(this)
        if (!DoorSession.isShowing()) ble.disconnect()
        super.onDestroy()
    }

    fun syncDeviceSettings() {
        if (!DoorSession.state.connected) return
        val s = repository.load()
        ble.send("SET_ANGLES:${s.restAngle}:${s.openAngle}")
        ble.send("SET_DIRECTION:${if (s.reverseServo) 1 else 0}")
        ble.send("SET_SPEED:${s.servoDelayMs}")
        ble.send("SET_PRESS_TIME:${s.pressTimeMs}")
        val installed = listOf(s.servoInstalled, s.ultrasonicInstalled, s.buttonInstalled,
            s.ledInstalled, s.buzzerInstalled)
        val enabled = listOf(s.servoEnabled, s.ultrasonicEnabled, s.buttonEnabled,
            s.ledEnabled, s.buzzerEnabled)
        for (index in 0..4) {
            ble.send("INSTALL:$index:${if (installed[index]) 1 else 0}")
            ble.send("ENABLE:$index:${if (enabled[index]) 1 else 0}")
        }
        ble.send("SET_AUTO:${if (s.autoOpen) 1 else 0}")
    }

    fun onBackgroundMessage(message: String) {
        val parts = message.split(':')
        val state = DoorSession.state
        when (parts.firstOrNull()) {
            "AUTH" -> if (parts.getOrNull(1) == "OK") {
                state.authorized = true
                state.connectionText = "사용 준비 완료"
            }
            "OPENED", "CLOSED", "MOVING" -> {
                state.isOpen = parts[0] == "OPENED"
                state.moving = parts[0] == "MOVING"
                state.currentAngle = parts.getOrNull(1)?.toIntOrNull()
                state.targetAngle = parts.getOrNull(2)?.toIntOrNull()
            }
            "DOOR_MODE" -> {
                state.doorDisabled = parts.getOrNull(1) == "1"
                state.heldOpen = parts.getOrNull(2) == "1"
            }
            "DIRECTION" -> state.reverseServo = parts.getOrNull(1) == "1"
            "EMERGENCY" -> state.emergencyAlert = parts.getOrNull(1) == "1"
            "MODE" -> state.registrationMode = parts.getOrNull(2) == "1"
            "ERROR" -> state.lastError = message
        }
    }

    fun onBackgroundRssi(rssi: Int) {
        val state = DoorSession.state
        state.rssi = rssi
        val settings = repository.load()
        if (settings.virtualSignal || !settings.autoOpen || !settings.calibrated ||
            !state.authorized || state.doorDisabled) {
            strongSince = null
            return
        }
        samples.addLast(rssi)
        while (samples.size > settings.sampleCount) samples.removeFirst()
        if (samples.size < settings.sampleCount) return
        val average = samples.average().toInt()
        state.averageRssi = average
        val minute = LocalTime.now().let { it.hour * 60 + it.minute }
        val withinHours = !settings.quietHours || if (settings.activeStartMinutes <= settings.activeEndMinutes)
            minute in settings.activeStartMinutes until settings.activeEndMinutes
            else minute >= settings.activeStartMinutes || minute < settings.activeEndMinutes
        if (!withinHours) { strongSince = null; return }
        val now = SystemClock.elapsedRealtime()
        if (average <= settings.threshold - settings.hysteresis) {
            rearmed = true
            strongSince = null
            return
        }
        if (average < settings.threshold || !rearmed || now - lastOpenAt < settings.cooldownMs) {
            strongSince = null
            return
        }
        if (strongSince == null) strongSince = now
        if (now - (strongSince ?: now) >= settings.holdMs && ble.send("OPEN")) {
            lastOpenAt = now
            strongSince = null
            rearmed = false
            repository.addLog("백그라운드 자동 열림 명령을 보냈습니다.")
        }
    }

    fun onBackgroundLog(message: String) { repository.addLog(message) }
}
