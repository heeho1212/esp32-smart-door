package com.example.smartdoor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class DoorSettings(
    val autoOpen: Boolean = false,
    val calibrated: Boolean = false,
    val threshold: Int = -65,
    val sampleCount: Int = 8,
    val holdMs: Int = 2000,
    val hysteresis: Int = 10,
    val cooldownMs: Int = 15000,
    val quietHours: Boolean = false,
    val activeStartMinutes: Int = 7 * 60,
    val activeEndMinutes: Int = 23 * 60,
    val simpleMode: Boolean = false,
    val restAngle: Int = 20,
    val openAngle: Int = 90,
    val reverseServo: Boolean = false,
    val servoDelayMs: Int = 20,
    val pressTimeMs: Int = 1000,
    val safetyCheck: Boolean = false,
    val safetyNearCm: Int = 80,
    val safetyResponseSeconds: Int = 30,
    val quickMode: String = "기본",
    val virtualSignal: Boolean = false,
    val virtualRssi: Int = -90,
    val virtualActuator: Boolean = false,
    val autoReconnect: Boolean = true,
    val servoInstalled: Boolean = true,
    val ultrasonicInstalled: Boolean = false,
    val buttonInstalled: Boolean = false,
    val ledInstalled: Boolean = false,
    val buzzerInstalled: Boolean = false,
    val servoEnabled: Boolean = true,
    val ultrasonicEnabled: Boolean = false,
    val buttonEnabled: Boolean = false,
    val ledEnabled: Boolean = false,
    val buzzerEnabled: Boolean = false,
    val ultrasonicPeriodMs: Int = 200,
    val ultrasonicFilter: Int = 1,
    val ledHoldMs: Int = 2000,
    val buzzerQuiet: Boolean = false,
    val buzzerFeedback: Boolean = true
)

data class DoorLog(val time: String, val message: String)

class SmartDoorState {
    var connected by mutableStateOf(false)
    var authorized by mutableStateOf(false)
    var connectionText by mutableStateOf("기기 연결 안 됨")
    var isOpen by mutableStateOf(false)
    var moving by mutableStateOf(false)
    var currentAngle by mutableStateOf<Int?>(null)
    var targetAngle by mutableStateOf<Int?>(null)
    var rssi by mutableStateOf<Int?>(null)
    var averageRssi by mutableStateOf<Int?>(null)
    var lastCommand by mutableStateOf("없음")
    var lastError by mutableStateOf("없음")
    var calibrationText by mutableStateOf("문 앞 기준을 설정하지 않았습니다.")
    var autoTestText by mutableStateOf("아직 시험하지 않았습니다.")
    var selfTestText by mutableStateOf("아직 실행하지 않았습니다.")
    var virtualConditionMet by mutableStateOf(false)
    var rssiHistory by mutableStateOf<List<Int>>(emptyList())
    var distanceCm by mutableStateOf<Float?>(null)
    var ultrasonicStatus by mutableStateOf("데이터 없음")
    var buttonPressed by mutableStateOf<Boolean?>(null)
    var buttonEvent by mutableStateOf("데이터 없음")
    var buttonCount by mutableStateOf(0)
    var buttonHoldMs by mutableStateOf(0)
    var ledOn by mutableStateOf<Boolean?>(null)
    var ledPattern by mutableStateOf("데이터 없음")
    var buzzerOn by mutableStateOf<Boolean?>(null)
    var lastBeepMs by mutableStateOf(0)
    var deviceMode by mutableStateOf("데이터 없음")
    var registrationMode by mutableStateOf(false)
    var reverseServo by mutableStateOf(false)
    var doorDisabled by mutableStateOf(false)
    var heldOpen by mutableStateOf(false)
    var emergencyAlert by mutableStateOf(false)
    var uptimeSeconds by mutableStateOf<Long?>(null)
    var lastHardwareAction by mutableStateOf("데이터 없음")
    var lastServoAt by mutableStateOf("데이터 없음")
    var lastSensorAt by mutableStateOf("데이터 없음")
    var lastButtonAt by mutableStateOf("데이터 없음")
    var lastLedAt by mutableStateOf("데이터 없음")
    var lastBuzzerAt by mutableStateOf("데이터 없음")
    var reconnectStatus by mutableStateOf("대기")
    var reconnectCount by mutableStateOf(0)
    var lastConnectedAt by mutableStateOf("없음")
    var lastConnectFailure by mutableStateOf("없음")
    var safetyPrompt by mutableStateOf(false)
    var safetyMessage by mutableStateOf("문 앞 상태를 확인하고 있습니다.")
}
