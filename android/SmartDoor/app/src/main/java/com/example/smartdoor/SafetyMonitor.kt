package com.example.smartdoor

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

object SafetyMonitor {
    private val detector = SafetyDetector()
    private val handler = Handler(Looper.getMainLooper())
    private var repository: SettingsRepository? = null
    private var lastSampleAt = 0L
    private var previousPhase = "IDLE"

    fun start(context: Context) {
        if (repository != null) return
        repository = SettingsRepository(context.applicationContext)
        handler.post(ticker)
    }

    fun sample(message: String) {
        val settings = repository?.load() ?: return
        if (!enabled(settings)) return
        lastSampleAt = SystemClock.elapsedRealtime()
        val value = message.substringAfter(':').toIntOrNull()
        val distance = value?.takeIf { it >= 0 }?.div(10f)
        DoorSession.state.distanceCm = distance
        detector.sample(distance, lastSampleAt, settings.safetyNearCm)
        publish()
    }

    private fun enabled(s: DoorSettings) =
        s.safetyCheck && s.ultrasonicInstalled && s.ultrasonicEnabled

    private val ticker = object : Runnable {
        override fun run() {
            val s = repository?.load()
            val now = SystemClock.elapsedRealtime()
            if (s != null) {
                // Lost BLE/sensor messages are a connection fault, not a disappearance.
                if (!enabled(s) || !DoorSession.state.connected ||
                    now - lastSampleAt > maxOf(3000L, s.ultrasonicPeriodMs * 3L)) {
                    if (detector.phase != "PROMPT" && detector.phase != "REQUESTED") detector.reset()
                    if (!enabled(s)) detector.reset()
                }
                detector.tick(now, s.safetyResponseSeconds)
                publish()
            }
            handler.postDelayed(this, 250)
        }
    }

    fun respond(help: Boolean) {
        detector.respond(help)
        publish()
        if (!help) DoorSession.state.safetyMessage = "괜찮다고 응답했습니다."
    }

    fun restart() { detector.reset(); publish() }

    private fun publish() {
        val state = DoorSession.state
        val phase = detector.phase
        state.safetyPrompt = phase == "PROMPT"
        state.safetyMessage = when (phase) {
            "ARMED" -> "문 앞 가까운 거리에서 감지 중입니다."
            "MISSING" -> "갑자기 감지가 사라졌습니다. 10초간 확인 중입니다."
            "PROMPT" -> "도움이 필요하십니까?"
            "REQUESTED" -> "도움을 요청했습니다"
            else -> "문 앞 상태를 확인하고 있습니다."
        }
        if (phase != previousPhase && (phase == "PROMPT" || phase == "REQUESTED"))
            repository?.addLog(state.safetyMessage)
        previousPhase = phase
    }
}
