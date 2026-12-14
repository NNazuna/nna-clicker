package com.nnazuna.nnaclicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryTest {
    private fun img(at: Long, goto: String? = null) = ImageStep(
        at, null, tw = 2, th = 2, tpl = IntArray(4), foundGoto = goto,
    )

    private fun rec(retries: Int = 0, rules: List<ImageStep> = emptyList()): Recording {
        val r = Recording(
            "t", "t", 0L,
            mutableListOf(RecGesture.tap(1f, 1f, 0)),
            mutableListOf(img(100)),
            mutableListOf(FlowStep(50, FlowStep.LABEL, ref = "lobby", name = "Lobby")),
        )
        r.recovery.addAll(rules)
        r.retries = retries
        return r
    }

    // Steps in order: tap (0), label Lobby (1), image (2).
    private val failedStep = 2

    @Test fun nothingToRecoverStops() {
        val p = Program(rec())
        assertFalse(p.canRecover)
        assertEquals(Program.STOP, p.recover(failedStep, null))
    }

    @Test fun ruleWithoutLabelRetriesTheFailedStep() {
        val rule = img(0)
        val p = Program(rec(rules = listOf(rule)))
        assertEquals(failedStep, p.recover(failedStep, rule))
        assertTrue(p.jumped)
        assertEquals(1, p.recovered)
    }

    @Test fun ruleWithLabelGoesThere() {
        val rule = img(0, goto = "lobby")
        val p = Program(rec(rules = listOf(rule)))
        assertEquals(1, p.recover(failedStep, rule))
    }

    @Test fun restartsTheLoopThenStops() {
        val p = Program(rec(retries = 2))
        assertTrue(p.canRecover)
        assertEquals(0, p.recover(failedStep, null))
        assertEquals(0, p.recover(failedStep, null))
        assertEquals(Program.STOP, p.recover(failedStep, null))
        assertEquals(2, p.restarts)
    }

    @Test fun restartsAreRefilledEachLoop() {
        val p = Program(rec(retries = 1))
        assertEquals(0, p.recover(failedStep, null))
        assertEquals(Program.STOP, p.recover(failedStep, null))
        p.reset()
        assertEquals(0, p.recover(failedStep, null))
    }

    @Test fun rulesThatKeepFailingFallBackToRestart() {
        val rule = img(0)
        val p = Program(rec(retries = 1, rules = listOf(rule)))
        repeat(Program.MAX_STREAK) { assertEquals(failedStep, p.recover(failedStep, rule)) }
        assertEquals(0, p.recover(failedStep, rule))
        // The restart clears the streak, so rules work again.
        assertEquals(failedStep, p.recover(failedStep, rule))
    }

    @Test fun foundImageClearsTheStreak() {
        val rule = img(0)
        val p = Program(rec(rules = listOf(rule)))
        repeat(Program.MAX_STREAK) { p.recover(failedStep, rule) }
        p.next(failedStep, found = true)
        assertEquals(failedStep, p.recover(failedStep, rule))
    }

    @Test fun retriesAreClamped() {
        val r = rec()
        r.retries = 999
        assertEquals(Recording.MAX_RETRIES, r.retries)
        r.retries = -3
        assertEquals(0, r.retries)
    }

    @Test fun copyKeepsRulesAndRetries() {
        val src = rec(retries = 3, rules = listOf(img(0)))
        val dst = Recording("x", "x", 0L, mutableListOf())
        dst.copyExtrasFrom(src)
        assertEquals(3, dst.retries)
        assertEquals(1, dst.recovery.size)
        src.screenW = 100; src.screenH = 200
        val scaled = src.scaledTo(50, 100)
        assertEquals(1, scaled.recovery.size)
        assertEquals(3, scaled.retries)
    }
}
