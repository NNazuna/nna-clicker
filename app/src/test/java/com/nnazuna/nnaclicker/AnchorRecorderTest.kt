package com.nnazuna.nnaclicker

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnchorRecorderTest {
    private val fw = 200
    private val fh = 300

    /** Two clearly different textured screens. */
    private fun screen(kind: Int, w: Int = fw, h: Int = fh) = ScreenFrame(w, h, IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        val on = if (kind == 0) (x / 5 + y / 5) % 2 == 0 else (x / 9) % 2 == 0
        if (on) 0xF0F0F0 else 0x2040C0
    })

    private val rec = AnchorRecorder(fw * 2, fh * 2)

    private fun anchors(n: Int): List<ImageStep?> {
        val gs = List(n) { RecGesture.tap(200f, 300f, 0) }
        rec.attachTo(gs)
        return gs.map { it.anchor }
    }

    @Test fun usesFrameFromBeforeTheTouch() {
        rec.onFrame(0, 150, screen(0))
        rec.onDown(200, 200f, 300f)
        rec.onUp(260)
        rec.onFrame(300, 450, screen(1))
        val a = anchors(1)[0]!!
        assertTrue(Anchor.present(screen(0), a))
        assertFalse(Anchor.present(screen(1), a))
    }

    @Test fun noFrameYetMeansNoPicture() {
        rec.onDown(100, 200f, 300f)
        rec.onUp(150)
        assertNull(anchors(1)[0])
    }

    @Test fun screenChangingAtTheTouchMeansNoPicture() {
        rec.onFrame(0, 150, screen(0))
        rec.onDown(300, 200f, 300f)
        rec.onFrame(210, 360, screen(1))
        rec.onUp(370)
        assertNull(anchors(1)[0])
    }

    @Test fun lateTouchEventIgnoresFrameFinishedAfterIt() {
        rec.onFrame(0, 150, screen(0))
        rec.onFrame(210, 360, screen(0))
        rec.onDown(300, 200f, 300f) // delivered after the second frame
        assertNotNull(anchors(1)[0])
    }

    @Test fun frameFromBeforeThePreviousTouchIsNotUsed() {
        rec.onFrame(0, 150, screen(0))
        rec.onDown(200, 200f, 300f)
        rec.onUp(260)
        rec.onDown(700, 200f, 300f)
        rec.onUp(760)
        val a = anchors(2)
        assertNotNull(a[0])
        assertNull(a[1])
    }

    @Test fun fastSequenceGetsNoPicture() {
        rec.onFrame(0, 150, screen(0))
        rec.onDown(200, 200f, 300f)
        rec.onUp(260)
        rec.onFrame(270, 420, screen(0))
        rec.onDown(260 + Anchor.MIN_GAP_MS - 1, 200f, 300f)
        assertNull(anchors(2)[1])
    }

    @Test fun rotatedFrameIsNotUsed() {
        rec.onFrame(0, 150, screen(0, fh, fw))
        rec.onDown(200, 200f, 300f)
        assertNull(anchors(1)[0])
    }

    /** Raw touch events in, recording with one picture per gesture out (landscape, two fingers). */
    @Test fun gestureBuilderReportsEachGestureOnce() {
        val r = AnchorRecorder(600, 400)
        r.onFrame(0, 150, screen(0, 300, 200))
        val eb = EvdevGestureBuilder(0, 599, 0, 399, 600, 400, 0, 0, r)
        fun ev(ms: Long, code: Int, v: Int) = eb.onEvent(ms * 1000, EvdevGestureBuilder.EV_ABS, code, v)
        fun syn(ms: Long) = eb.onEvent(ms * 1000, EvdevGestureBuilder.EV_SYN, EvdevGestureBuilder.SYN_REPORT, 0)
        fun down(ms: Long, slot: Int, x: Int, y: Int) {
            ev(ms, EvdevGestureBuilder.ABS_MT_SLOT, slot); ev(ms, EvdevGestureBuilder.ABS_MT_TRACKING_ID, slot + 1)
            ev(ms, EvdevGestureBuilder.ABS_MT_POSITION_X, x); ev(ms, EvdevGestureBuilder.ABS_MT_POSITION_Y, y); syn(ms)
        }
        fun up(ms: Long, slot: Int) {
            ev(ms, EvdevGestureBuilder.ABS_MT_SLOT, slot); ev(ms, EvdevGestureBuilder.ABS_MT_TRACKING_ID, -1); syn(ms)
        }
        down(200, 0, 300, 200); down(220, 1, 100, 100)
        assertTrue(r.touching)
        up(260, 0); assertTrue(r.touching)
        up(280, 1); assertFalse(r.touching)
        r.onFrame(400, 550, screen(1, 300, 200))
        down(700, 0, 300, 200); up(760, 0)
        r.attachTo(eb.gestures)
        assertEquals(2, eb.gestures.size)
        val out = Recording.fromJson(JSONObject(Recording("t", "t", 0, eb.gestures).toJson().toString()))
        assertTrue(out.gestures.size == 2)
        assertEquals(300, eb.gestures[0].anchor!!.let { it.x + it.w / 2 })
        assertTrue(Anchor.present(screen(0, 300, 200), eb.gestures[0].anchor!!))
        assertTrue(Anchor.present(screen(1, 300, 200), eb.gestures[1].anchor!!))
    }
}
