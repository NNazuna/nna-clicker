package com.nnazuna.nnaclicker

import com.nnazuna.nnaclicker.AnchorWait.Result
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnchorWaitTest {
    private val fw = 200
    private val fh = 300
    private val end = Anchor.TIMEOUT_MS

    private fun screen(kind: Int) = ScreenFrame(fw, fh, IntArray(fw * fh) { i ->
        val x = i % fw; val y = i / fw
        val on = if (kind == 0) (x / 5 + y / 5) % 2 == 0 else (x / 9) % 2 == 0
        if (on) 0xF0F0F0 else 0x2040C0
    })

    private val anchor = Anchor.cut(screen(0), 200f, 300f, fw * 2, fh * 2)!!
    private val w = AnchorWait(anchor, 0)

    @Test fun touchesRightAwayWhenTheScreenIsThere() {
        assertEquals(Result.TOUCH, w.check(screen(0), 100))
        assertFalse(w.waited)
    }

    @Test fun waitsThenTouches() {
        assertEquals(Result.WAIT, w.check(screen(1), 100))
        assertEquals(Result.TOUCH, w.check(screen(0), 5000))
        assertTrue(w.waited)
    }

    @Test fun neverTouchesTheWrongScreen() {
        assertEquals(Result.WAIT, w.check(screen(1), end - 1))
        assertEquals(Result.MISSED, w.check(screen(1), end))
        val (step, closest, need) = RunLogEntry.parse(w.missedText(4))
        assertEquals(5, step)
        assertTrue(closest in 0..74)
        assertEquals(75, need)
    }

    @Test fun failedCaptureIsTriedAgain() {
        assertEquals(Result.WAIT, w.check(null, 100))
        assertEquals(Result.TOUCH, w.check(screen(0), 440))
        // Only the capture was late, not the screen.
        assertFalse(w.waited)
    }

    @Test fun capturesThatKeepFailingNeverTouch() {
        assertEquals(Result.WAIT, w.check(null, 100))
        assertEquals(Result.MISSED, w.check(null, end))
        val text = w.missedText(2)
        assertTrue(text, text.contains("screenshots failed"))
        assertEquals(Triple(3, -1, -1), RunLogEntry.parse(text))
    }

    @Test fun pausedTimeDoesNotCount() {
        w.extend(1000)
        assertEquals(Result.WAIT, w.check(screen(1), end + 999))
        assertEquals(Result.MISSED, w.check(screen(1), end + 1000))
    }

    private fun tapProgram(retries: Int, rules: List<ImageStep> = emptyList()): Program {
        val r = Recording("t", "t", 0, mutableListOf(RecGesture.tap(1f, 1f, 0), RecGesture.tap(1f, 1f, 500)))
        r.retries = retries
        r.recovery.addAll(rules)
        return Program(r)
    }

    @Test fun missedTouchRecoversOrStops() {
        val none = tapProgram(0)
        assertFalse(none.canRecover)
        val p = tapProgram(1)
        p.screenMissed()
        assertEquals(0, p.recover(1, null))
        p.screenMissed()
        assertEquals(Program.STOP, p.recover(1, null))
        assertEquals(2, p.smartMissed)
    }

    @Test fun ruleTriesTheMissedTouchAgainAndFoundScreenClearsTheStreak() {
        val rule = ImageStep(0, null, tw = 2, th = 2, tpl = IntArray(4))
        val p = tapProgram(0, listOf(rule))
        repeat(Program.MAX_STREAK) { assertEquals(1, p.recover(1, rule)) }
        assertEquals(Program.STOP, p.recover(1, rule))
        p.screenFound(waited = false)
        assertEquals(0, p.smartWaited)
        assertEquals(1, p.recover(1, rule))
        p.screenFound(waited = true)
        assertEquals(1, p.smartWaited)
    }

    private fun entry(time: Long, rec: String = "a", done: Boolean = true, waited: Int = 0, missed: Int = 0) =
        RunLogEntry(time, rec, rec, 0, -1, -1, -1, "m", waited = waited, missed = missed, touch = !done, done = done)

    @Test fun runLogKeepsCounts() {
        val e = RunLogEntry.fromJson(JSONObject(entry(1, done = false, waited = 3, missed = 1).toJson().toString()))
        assertEquals("3 taps waited · 1 not tapped", e.smartText)
        assertTrue(e.touch)
        assertFalse(e.done)
        assertEquals("1 tap waited", entry(1, waited = 1).smartText)
        // Entries saved by older versions.
        assertEquals("", RunLogEntry.fromJson(JSONObject("""{"time":1,"rec":"a"}""")).smartText)
    }

    @Test fun normalRunsAreKeptOncePerRecording() {
        val old = listOf(entry(3), entry(2, done = false), entry(1, rec = "b"))
        assertEquals(listOf(4L, 2L, 1L), RunLogEntry.add(entry(4), old).map { it.time })
        assertEquals(listOf(4L, 3L, 2L, 1L), RunLogEntry.add(entry(4, done = false), old).map { it.time })
    }

    @Test fun countsAreReadBack() {
        assertEquals(Pair(4, 2), RunLogEntry.parseCounts("4 2"))
        assertEquals(Pair(0, 0), RunLogEntry.parseCounts(""))
    }
}
