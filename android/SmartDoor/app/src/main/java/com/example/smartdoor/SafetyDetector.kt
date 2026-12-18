package com.example.smartdoor

/** Sensor heuristic only: this does not identify a person or diagnose a fall. */
class SafetyDetector {
    var phase = "IDLE"
        private set
    private var nearSince: Long? = null
    private var lastDistance: Float? = null
    private var missingSince = 0L
    private var promptSince = 0L

    fun reset() {
        phase = "IDLE"; nearSince = null; lastDistance = null
    }

    fun sample(distance: Float?, now: Long, nearCm: Int) {
        if (phase == "PROMPT" || phase == "REQUESTED") return
        val previous = lastDistance
        if (distance != null && distance <= nearCm) {
            if (phase == "MISSING") phase = "ARMED"
            if (nearSince == null) nearSince = now
            if (now - nearSince!! >= 600) phase = "ARMED"
        } else if (phase == "ARMED") {
            val sudden = distance == null || previous != null &&
                distance - previous >= maxOf(30f, nearCm * 0.5f)
            if (sudden) { phase = "MISSING"; missingSince = now }
            else reset() // A gradual retreat cancels the near-door observation.
        } else if (phase != "MISSING") reset()
        lastDistance = distance
    }

    fun tick(now: Long, responseSeconds: Int) {
        if (phase == "MISSING" && now - missingSince >= 10_000) {
            phase = "PROMPT"; promptSince = now
        } else if (phase == "PROMPT" && now - promptSince >= responseSeconds * 1000L) {
            phase = "REQUESTED"
        }
    }

    fun respond(help: Boolean) {
        if (phase != "PROMPT") return
        if (help) phase = "REQUESTED" else reset()
    }
}
