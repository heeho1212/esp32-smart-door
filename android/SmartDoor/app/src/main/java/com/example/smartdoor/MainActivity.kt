package com.example.smartdoor

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import androidx.compose.material3.AlertDialog
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import java.time.LocalTime
import java.util.ArrayDeque

private enum class Page { HOME, AUTO, SAFETY, LOGS, ADMIN, HARDWARE, MONITOR }

class MainActivity : ComponentActivity() {
    private val state = DoorSession.state
    private lateinit var repository: SettingsRepository
    private lateinit var ble: BleManager
    private val handler = Handler(Looper.getMainLooper())
    private var settings by mutableStateOf(DoorSettings())
    private var logs by mutableStateOf<List<DoorLog>>(emptyList())
    private var page by mutableStateOf(Page.HOME)
    private var calibrating by mutableStateOf(false)
    private val calibrationSamples = mutableListOf<Int>()
    private val recentRssi = ArrayDeque<Int>()
    private var strongSince: Long? = null
    private var rearmed = true
    private var lastAutoOpenAt = 0L
    private var pendingConnect = false
    private var showRegistration by mutableStateOf(false)
    private var lastDoorState: String? = null
    private val virtualTicker = object : Runnable {
        override fun run() {
            if (settings.virtualSignal) handleRssi(settings.virtualRssi)
            handler.postDelayed(this, 1000L)
        }
    }

    private val finishCalibration = Runnable {
        calibrating = false
        ble.fastRssi = false
        if (calibrationSamples.size < 5) {
            state.calibrationText = "측정값이 부족합니다. 기기를 연결하고 다시 시도하세요."
            log("문 앞 기준 설정에 실패했습니다.")
        } else {
            val ordered = calibrationSamples.sorted()
            val average = ordered.drop(1).dropLast(1).average().toInt()
            updateSettings(settings.copy(
                threshold = (average - 4).coerceIn(-95, -35), calibrated = true
            ))
            state.calibrationText = "문 앞 기준 설정 완료"
            log("문 앞 기준을 설정했습니다.")
        }
        calibrationSamples.clear()
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasPermissions()) {
                state.connectionText = "기기 연결 안 됨"
                if (pendingConnect) ble.connect()
                startBackgroundConnection()
                requestNotificationPermission()
            } else {
                state.connectionText = "Bluetooth 권한을 확인해주세요"
                state.lastError = "권한 거부"
                log("Bluetooth 권한을 허용하지 않았습니다.")
            }
            pendingConnect = false
        }

    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = SettingsRepository(this)
        settings = repository.load()
        // A fresh launch never authorizes physical movement from a virtual RSSI value.
        if (settings.virtualActuator) settings = settings.copy(virtualActuator = false).also(repository::save)
        logs = repository.addLog("앱을 시작했습니다.")
        ble = DoorSession.manager(this)
        ble.autoReconnect = settings.autoReconnect
        setContent {
            val darkTheme = isSystemInDarkTheme()
            SideEffect {
                val systemBarBackground = if (darkTheme) android.graphics.Color.rgb(17, 21, 27)
                    else android.graphics.Color.rgb(245, 247, 250)
                window.decorView.setBackgroundColor(systemBarBackground)
                @Suppress("DEPRECATION")
                window.statusBarColor = systemBarBackground
                @Suppress("DEPRECATION")
                window.navigationBarColor = systemBarBackground
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            MaterialTheme(colorScheme = if (darkTheme) DoorDarkColors else DoorLightColors) {
                if (state.safetyPrompt) AlertDialog(
                    onDismissRequest = { },
                    title = { Text("도움이 필요하십니까?") },
                    text = { Text("응답이 없으면 설정된 대기 시간 후 도움 요청 메시지가 표시됩니다.") },
                    confirmButton = { TextButton(onClick = { SafetyMonitor.respond(false) }) { Text("괜찮습니다") } },
                    dismissButton = { TextButton(onClick = { SafetyMonitor.respond(true) }) { Text("도움 요청") } }
                )
                if (showRegistration) AlertDialog(
                    onDismissRequest = { showRegistration = false },
                    title = { Text("사용자 등록 · 재등록") },
                    text = { Text("ESP32 버튼을 3초간 누른 뒤 손을 떼세요. LED가 깜빡이는 60초 안에 아래 버튼을 누르세요. 기존 사용자 등록 정보는 삭제하지 않아요.") },
                    confirmButton = { TextButton(onClick = {
                        showRegistration = false
                        if (hasPermissions()) {
                            startBackgroundConnection()
                            ble.registerAgain()
                        } else {
                            pendingConnect = true
                            permissionLauncher.launch(requiredPermissions())
                        }
                    }) { Text("등록 모드에서 다시 연결") } },
                    dismissButton = { TextButton(onClick = { showRegistration = false }) { Text("취소") } }
                )
                Scaffold(
                    modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
                    contentWindowInsets = WindowInsets(0),
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        Surface(color = MaterialTheme.colorScheme.background) {
                            Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(32.dp)
                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center) {
                                    Text("D", color = MaterialTheme.colorScheme.onPrimary,
                                        fontWeight = FontWeight.Bold)
                                }
                                Text("Smart Door", Modifier.weight(1f).padding(start = 10.dp),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold)
                                TextButton(onClick = {
                                    page = if (page == Page.ADMIN || page == Page.HARDWARE || page == Page.MONITOR)
                                        Page.HOME else Page.ADMIN
                                }) {
                                    Text(if (page == Page.ADMIN || page == Page.HARDWARE || page == Page.MONITOR)
                                        "완료" else "관리자")
                                }
                            }
                        }
                    },
                    bottomBar = {
                        if (page != Page.ADMIN && page != Page.HARDWARE && page != Page.MONITOR && !settings.simpleMode) {
                            NavigationBar(containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 0.dp) {
                                listOf(
                                    Page.HOME to "홈",
                                    Page.AUTO to "자동 열림",
                                    Page.SAFETY to "안전",
                                    Page.LOGS to "기록"
                                ).forEach { (target, label) ->
                                    NavigationBarItem(
                                        selected = page == target,
                                        onClick = { page = target },
                                        icon = {
                                            Box(Modifier.size(6.dp).background(
                                                if (page == target) MaterialTheme.colorScheme.primary
                                                else Color.Transparent, CircleShape))
                                        },
                                        label = { Text(label, fontWeight = if (page == target)
                                            FontWeight.Bold else FontWeight.Medium) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            indicatorColor = Color.Transparent)
                                    )
                                }
                            }
                        }
                    }
                ) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        if (state.safetyMessage == "도움을 요청했습니다") Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()) {
                            Text("도움을 요청했습니다", Modifier.padding(20.dp),
                                color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                        if (settings.virtualSignal) Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth()) {
                            Text("가상 신호 사용 중  ·  ${settings.virtualRssi} dBm",
                                Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.labelLarge)
                        }
                        key(page) { when (page) {
                            Page.HOME -> HomeScreen(
                                state, settings, ::connect, { showRegistration = true }, ::manualDoorAction,
                                ::toggleAuto,
                                onSimpleToggle = {
                                    updateSettings(settings.copy(simpleMode = !settings.simpleMode))
                                    log(if (settings.simpleMode) "간편 모드를 켰습니다."
                                        else "간편 모드를 껐습니다.")
                                },
                                onAutoPage = { page = Page.AUTO }
                            )
                            Page.AUTO -> AutoOpenScreen(
                                state, settings, calibrating, ::toggleAuto,
                                ::calibrate, ::updateSettings, ::quickMode
                            )
                            Page.SAFETY -> SafetyScreen(state, settings,
                                onChange = ::updateSettings,
                                onSafe = {
                                    SafetyMonitor.respond(false)
                                    log("문 앞 안전 확인에 응답했습니다.")
                                },
                                onHelp = {
                                    SafetyMonitor.respond(true)
                                    log("도움 요청을 선택했습니다.")
                                })
                            Page.LOGS -> LogScreen(logs)
                            Page.ADMIN -> AdminScreen(
                                state, settings, ::updateSettings,
                                onApplyServo = {
                                    syncServoSettings()
                                    log("관리자 서보 설정을 적용했습니다.")
                                },
                                onOpenTest = {
                                    if (ble.send("HOLD_OPEN")) log("문 열림 동작을 시험했습니다.")
                                },
                                onCloseTest = {
                                    if (ble.send("CLOSE")) log("원위치 동작을 시험했습니다.")
                                },
                                onAutoTest = {
                                    testAutoCondition()
                                },
                                onSelfTest = {
                                    selfTest()
                                },
                                onReset = {
                                    updateSettings(DoorSettings())
                                    syncServoSettings()
                                    log("설정을 기본값으로 복원했습니다.")
                                },
                                onHardware = { page = Page.HARDWARE },
                                onMonitor = { page = Page.MONITOR },
                                onDisconnect = { ble.userDisconnect() }
                            )
                            Page.HARDWARE -> HardwareScreen(state, settings, ::updateSettings,
                                onCommand = { command ->
                                    if (ble.send(command)) log("하드웨어 시험: $command")
                                }, onBack = { page = Page.ADMIN })
                            Page.MONITOR -> MonitorScreen(state, settings,
                                onBack = { page = Page.ADMIN })
                        } }
                    }
                }
            }
        }
        if (!hasPermissions()) permissionLauncher.launch(requiredPermissions())
        else requestNotificationPermission()
    }

    private fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPermissions() = requiredPermissions().all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun connect() {
        if (hasPermissions()) {
            startBackgroundConnection()
            ble.connect()
        }
        else {
            pendingConnect = true
            permissionLauncher.launch(requiredPermissions())
        }
    }

    private fun manualDoorAction() {
        if (!state.authorized) {
            state.connectionText = "기기 등록 PIN으로 인증한 뒤 사용하세요"
            return
        }
        if (state.doorDisabled) {
            state.connectionText = "기기 버튼을 세 번 눌러 열림 차단을 해제하세요"
            return
        }
        val command = if (state.isOpen || state.heldOpen || state.moving &&
            state.targetAngle == (if (settings.reverseServo) settings.restAngle else settings.openAngle))
            "CLOSE" else "HOLD_OPEN"
        if (ble.send(command)) {
            log(if (command == "CLOSE") "문손잡이를 원위치로 돌렸습니다."
                else "문 열기 버튼을 사용했습니다.")
        } else state.connectionText = "먼저 기기를 연결해주세요"
    }

    private fun toggleAuto() {
        if (!settings.autoOpen && !settings.calibrated) {
            state.calibrationText = "먼저 문 앞 기준을 설정해주세요."
            page = Page.AUTO
            return
        }
        updateSettings(settings.copy(autoOpen = !settings.autoOpen))
        strongSince = null
        rearmed = true
        log(if (settings.autoOpen) "자동 열림을 켰습니다." else "자동 열림을 껐습니다.")
    }

    private fun updateSettings(updated: DoorSettings) {
        val previous = settings
        settings = updated
        repository.save(updated)
        if (::ble.isInitialized) ble.autoReconnect = updated.autoReconnect
        if (previous.autoReconnect != updated.autoReconnect) {
            if (updated.autoReconnect) startBackgroundConnection()
            else stopService(Intent(this, DoorConnectionService::class.java))
        }
        if (previous.virtualSignal != updated.virtualSignal) {
            recentRssi.clear()
            state.averageRssi = null
            state.rssiHistory = emptyList()
            strongSince = null
            rearmed = true
        }
        if (!updated.ultrasonicInstalled || !updated.ultrasonicEnabled) {
            state.distanceCm = null
            state.ultrasonicStatus = "사용 안 함"
        }
        if (!updated.buttonInstalled || !updated.buttonEnabled) {
            state.buttonPressed = null
            state.buttonHoldMs = 0
        }
        if (!updated.ledInstalled || !updated.ledEnabled) state.ledOn = null
        if (!updated.buzzerInstalled || !updated.buzzerEnabled) state.buzzerOn = null
        while (recentRssi.size > updated.sampleCount) recentRssi.removeFirst()
        if (updated.virtualSignal && (!previous.virtualSignal || previous.virtualRssi != updated.virtualRssi))
            handleRssi(updated.virtualRssi)
        if (::ble.isInitialized && state.connected) syncHardwareSettings(previous, updated)
    }

    private fun quickMode(name: String) {
        if (name != "장시간 외출" && !settings.calibrated) {
            state.calibrationText = "먼저 문 앞 기준을 설정해주세요."
            return
        }
        val updated = when (name) {
            "귀가할 때" -> settings.copy(autoOpen = true, cooldownMs = 30000, quickMode = name)
            "짐을 들고 있을 때" -> settings.copy(autoOpen = true, cooldownMs = 15000, quickMode = name)
            "환기할 때" -> settings.copy(autoOpen = true, cooldownMs = 10000, quickMode = name)
            else -> settings.copy(autoOpen = false, quickMode = "장시간 외출")
        }
        updateSettings(updated)
        strongSince = null
        rearmed = true
        log("$name 설정을 선택했습니다.")
    }

    private fun calibrate() {
        if (settings.virtualSignal) {
            state.calibrationText = "실제 신호 모드에서 문 앞 기준을 설정하세요."
            return
        }
        if (!state.connected) {
            state.calibrationText = "기기를 연결한 뒤 다시 시도하세요."
            return
        }
        if (calibrating) return
        if (settings.autoOpen) updateSettings(settings.copy(autoOpen = false))
        calibrationSamples.clear()
        calibrating = true
        ble.fastRssi = true
        state.calibrationText = "문 앞 기준을 측정하고 있습니다..."
        handler.postDelayed(finishCalibration, 5000L)
    }

    private fun syncServoSettings() {
        if (!state.connected) return
        ble.send("SET_ANGLES:${settings.restAngle}:${settings.openAngle}")
        ble.send("SET_DIRECTION:${if (settings.reverseServo) 1 else 0}")
        ble.send("SET_SPEED:${settings.servoDelayMs}")
        ble.send("SET_PRESS_TIME:${settings.pressTimeMs}")
        syncHardwareSettings(null, settings)
    }

    private fun syncHardwareSettings(old: DoorSettings?, current: DoorSettings) {
        if (!state.connected) return
        val installs = listOf(current.servoInstalled, current.ultrasonicInstalled,
            current.buttonInstalled, current.ledInstalled, current.buzzerInstalled)
        val enables = listOf(current.servoEnabled, current.ultrasonicEnabled,
            current.buttonEnabled, current.ledEnabled, current.buzzerEnabled)
        val oldInstalls = old?.let { listOf(it.servoInstalled, it.ultrasonicInstalled,
            it.buttonInstalled, it.ledInstalled, it.buzzerInstalled) }
        val oldEnables = old?.let { listOf(it.servoEnabled, it.ultrasonicEnabled,
            it.buttonEnabled, it.ledEnabled, it.buzzerEnabled) }
        for (index in 0..4) {
            if (oldInstalls == null || oldInstalls[index] != installs[index])
                ble.send("INSTALL:$index:${if (installs[index]) 1 else 0}")
            if (oldEnables == null || oldEnables[index] != enables[index])
                ble.send("ENABLE:$index:${if (enables[index]) 1 else 0}")
        }
        if (old == null || old.ultrasonicPeriodMs != current.ultrasonicPeriodMs)
            ble.send("SET_ULTRA_PERIOD:${current.ultrasonicPeriodMs}")
        if (old == null || old.ultrasonicFilter != current.ultrasonicFilter)
            ble.send("SET_ULTRA_FILTER:${current.ultrasonicFilter}")
        if (old == null || old.ledHoldMs != current.ledHoldMs)
            ble.send("SET_LED_HOLD:${current.ledHoldMs}")
        if (old == null || old.buzzerQuiet != current.buzzerQuiet)
            ble.send("SET_BUZZER_QUIET:${if (current.buzzerQuiet) 1 else 0}")
        if (old == null || old.buzzerFeedback != current.buzzerFeedback)
            ble.send("SET_BUTTON_BEEP:${if (current.buzzerFeedback) 1 else 0}")
        if (old == null || old.autoOpen != current.autoOpen)
            ble.send("SET_AUTO:${if (current.autoOpen) 1 else 0}")
    }

    private fun handleMessage(message: String) {
        val parts = message.split(":")
        val receivedAt = LocalTime.now().toString().take(8)
        when (parts.firstOrNull()) {
            "AUTH" -> if (parts.getOrNull(1) == "OK") {
                state.authorized = true
                state.connectionText = "사용 준비 완료"
                log("기기 등록 및 인증이 완료되었습니다.")
            }
            "DOOR_MODE" -> {
                state.doorDisabled = parts.getOrNull(1) == "1"
                state.heldOpen = parts.getOrNull(2) == "1"
            }
            "DIRECTION" -> state.reverseServo = parts.getOrNull(1) == "1"
            "EMERGENCY" -> state.emergencyAlert = parts.getOrNull(1) == "1"
            "OPENED", "CLOSED", "MOVING", "SERVO" -> {
                if (parts[0] == "CLOSED" && lastDoorState != null &&
                    lastDoorState != "CLOSED") {
                    log("문손잡이가 원위치로 돌아왔습니다.")
                }
                state.moving = parts[0] == "MOVING" ||
                    (parts[0] == "SERVO" && parts.getOrNull(1) != parts.getOrNull(2))
                state.isOpen = parts[0] == "OPENED" ||
                    (parts[0] == "SERVO" && parts.getOrNull(3) == "1")
                state.currentAngle = parts.getOrNull(1)?.toIntOrNull()
                state.targetAngle = parts.getOrNull(2)?.toIntOrNull()
                lastDoorState = parts[0]
                state.lastServoAt = receivedAt
            }
            "DIST" -> {
                val distance10 = parts.getOrNull(1)?.toIntOrNull()
                state.distanceCm = distance10?.takeIf { it >= 0 }?.div(10f)
                state.ultrasonicStatus = if (state.distanceCm == null) "측정 실패" else "정상"
                state.lastHardwareAction = "초음파 측정"
                state.lastSensorAt = receivedAt
            }
            "BUTTON" -> {
                state.buttonPressed = parts.getOrNull(1) == "1"
                state.buttonCount = parts.getOrNull(2)?.toIntOrNull() ?: 0
                state.buttonHoldMs = parts.getOrNull(3)?.toIntOrNull() ?: 0
                state.lastHardwareAction = "버튼 입력"
                state.lastButtonAt = receivedAt
            }
            "LED" -> {
                state.ledOn = parts.getOrNull(1) == "1"
                state.ledPattern = parts.getOrNull(2) ?: "BASE"
                state.lastHardwareAction = "LED 상태 변경"
                state.lastLedAt = receivedAt
            }
            "BUZZER" -> {
                state.buzzerOn = parts.getOrNull(1) == "1"
                state.lastBeepMs = parts.getOrNull(2)?.toIntOrNull() ?: 0
                state.lastHardwareAction = "부저 동작"
                state.lastBuzzerAt = receivedAt
            }
            "MODE" -> {
                state.deviceMode = if (parts.getOrNull(1) == "1") "자동 열림 켜짐" else "자동 열림 꺼짐"
                state.registrationMode = parts.getOrNull(2) == "1"
                if (settings.autoOpen != (parts.getOrNull(1) == "1"))
                    updateSettings(settings.copy(autoOpen = parts.getOrNull(1) == "1"))
            }
            "EVENT" -> {
                state.buttonEvent = parts.drop(1).joinToString(":")
                state.lastHardwareAction = "버튼: ${state.buttonEvent}"
                log("기기 버튼 동작: ${state.buttonEvent}")
            }
            "TEST" -> {
                state.selfTestText = message
                log("기기 자가진단 결과를 받았습니다.")
            }
            "UPTIME" -> state.uptimeSeconds = parts.getOrNull(1)?.toLongOrNull()
            "FLAGS" -> state.lastHardwareAction = "설치·활성화 상태 수신"
            "ERROR" -> {
                state.lastError = message
                log("문 열림 장치에서 오류를 알렸습니다.")
            }
        }
    }

    private fun handleRssi(rssi: Int) {
        if (calibrating) calibrationSamples.add(rssi)
        val activeRssi = if (settings.virtualSignal) settings.virtualRssi else rssi
        state.rssiHistory = (state.rssiHistory + activeRssi).takeLast(30)
        recentRssi.addLast(activeRssi)
        while (recentRssi.size > settings.sampleCount) recentRssi.removeFirst()
        if (recentRssi.size < settings.sampleCount) return
        val average = recentRssi.average().toInt()
        state.averageRssi = average
        state.virtualConditionMet = settings.virtualSignal && average >= settings.threshold
        if (calibrating || !settings.autoOpen || !settings.calibrated || state.doorDisabled ||
            !state.authorized || !withinActiveHours()) {
            strongSince = null
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (average <= settings.threshold - settings.hysteresis) {
            rearmed = true
            strongSince = null
            return
        }
        if (average < settings.threshold || !rearmed ||
            now - lastAutoOpenAt < settings.cooldownMs) {
            strongSince = null
            return
        }
        if (strongSince == null) strongSince = now
        if (now - (strongSince ?: now) >= settings.holdMs) {
            if (settings.virtualSignal && !settings.virtualActuator) {
                state.autoTestText = "자동 열림 조건 충족 · 실제 서보 동작 차단됨"
                strongSince = null
                rearmed = false
                return
            }
            if (ble.send("OPEN")) {
                lastAutoOpenAt = now
                rearmed = false
                log("자동 열림 명령을 보냈습니다.")
            }
            strongSince = null
        }
    }

    private fun withinActiveHours(): Boolean {
        if (!settings.quietHours) return true
        val minute = LocalTime.now().let { it.hour * 60 + it.minute }
        val start = settings.activeStartMinutes
        val end = settings.activeEndMinutes
        return if (start <= end) minute in start until end
            else minute >= start || minute < end
    }

    private fun testAutoCondition() {
        val average = state.averageRssi
        state.autoTestText = when {
            !state.connected -> "기기를 먼저 연결하세요."
            average == null -> "신호 측정값이 아직 충분하지 않습니다."
            !settings.calibrated -> "문 앞 기준을 먼저 설정하세요."
            !withinActiveHours() -> "현재는 자동 열림 사용 시간대가 아닙니다."
            average < settings.threshold -> "현재 신호는 자동 열림 기준보다 약합니다."
            else -> "현재 신호는 기준을 충족합니다. 실제 동작에는 유지시간도 필요합니다."
        }
        log("자동 열림 조건을 시험했습니다.")
    }

    private fun selfTest() {
        state.selfTestText = if (state.authorized && ble.send("SELFTEST"))
            "ESP32 자가진단 결과를 기다리고 있습니다."
        else "기기를 인증하고 다시 실행하세요."
        log("자가진단을 실행했습니다.")
    }

    private fun log(message: String) {
        logs = repository.addLog(message)
    }

    override fun onStart() {
        super.onStart()
        DoorSession.show(this)
        if (::ble.isInitialized) ble.resume()
        startBackgroundConnection()
        handler.removeCallbacks(virtualTicker)
        handler.post(virtualTicker)
    }

    override fun onStop() {
        DoorSession.hide(this)
        handler.removeCallbacks(virtualTicker)
        if (::ble.isInitialized) {
            if (!DoorSession.hasService()) ble.pause()
            ble.fastRssi = false
        }
        strongSince = null
        recentRssi.clear()
        if (calibrating) {
            handler.removeCallbacks(finishCalibration)
            calibrating = false
            calibrationSamples.clear()
            state.calibrationText = "측정이 중단되었습니다. 다시 시도하세요."
        }
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(finishCalibration)
        if (::ble.isInitialized && !DoorSession.hasService()) ble.disconnect()
        super.onDestroy()
    }

    internal fun onBleReady() = syncServoSettings()
    internal fun onBleMessage(message: String) = handleMessage(message)
    internal fun onBleRssi(rssi: Int) { if (!settings.virtualSignal) handleRssi(rssi) }
    internal fun onBleLog(message: String) = log(message)

    private fun startBackgroundConnection() {
        if (!settings.autoReconnect || !hasPermissions() || DoorSession.hasService()) return
        try {
            ContextCompat.startForegroundService(this, Intent(this, DoorConnectionService::class.java))
        } catch (_: RuntimeException) {
            state.reconnectStatus = "백그라운드 연결을 시작할 수 없음"
        }
    }

    private fun requestNotificationPermission() {
        val prefs = getSharedPreferences("smart_door_settings", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !prefs.getBoolean("notificationAsked", false) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("notificationAsked", true).apply()
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
