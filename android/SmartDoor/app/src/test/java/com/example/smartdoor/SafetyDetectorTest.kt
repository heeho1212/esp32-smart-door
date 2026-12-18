package com.example.smartdoor

import org.junit.Assert.assertEquals
import org.junit.Test

class SafetyDetectorTest {
    private fun armed() = SafetyDetector().also {
        it.sample(60f, 0, 80); it.sample(60f, 600, 80)
    }

    @Test fun suddenLossWaitsTenSecondsThenResponseDeadline() {
        val d = armed()
        d.sample(null, 1000, 80)
        d.tick(10999, 30); assertEquals("MISSING", d.phase)
        d.tick(11000, 30); assertEquals("PROMPT", d.phase)
        d.tick(40999, 30); assertEquals("PROMPT", d.phase)
        d.tick(41000, 30); assertEquals("REQUESTED", d.phase)
    }
    @Test fun gradualRetreatDoesNotPrompt() {
        val d = armed()
        for ((i, cm) in listOf(70f, 80f, 90f, 110f).withIndex())
            d.sample(cm, 1000L + i * 200, 80)
        d.sample(null, 2000, 80); d.tick(30000, 30)
        assertEquals("IDLE", d.phase)
    }
    @Test fun suddenJumpAndSafeResponse() {
        val d = armed()
        d.sample(250f, 1000, 80); d.tick(11000, 10)
        assertEquals("PROMPT", d.phase)
        d.respond(false); d.tick(90000, 10)
        assertEquals("IDLE", d.phase)
    }
    @Test fun ReturningNearCancelsPendingPrompt() {
        val d = armed()
        d.sample(null, 1000, 80); d.sample(60f, 2000, 80)
        d.tick(20000, 30); assertEquals("ARMED", d.phase)
    }
    @Test fun helpResponseRequestsImmediately() {
        val d = armed()
        d.sample(null, 1000, 80); d.tick(11000, 30)
        d.respond(true); assertEquals("REQUESTED", d.phase)
    }
    @Test fun loneNearSampleDoesNotArm() {
        val d = SafetyDetector()
        d.sample(60f, 0, 80); d.sample(null, 200, 80); d.tick(20000, 30)
        assertEquals("IDLE", d.phase)
    }
}
