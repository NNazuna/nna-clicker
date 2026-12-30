package com.nnazuna.nnaclicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnchorTest {
    private val fw = 200
    private val fh = 300
    private val screenW = fw * 2
    private val screenH = fh * 2

    /** Half-resolution frame with a textured gray background and a checkered "button" at (bx, by). */
    private fun frame(bx: Int, by: Int, button: Boolean = true) = ScreenFrame(fw, fh, IntArray(fw * fh) { i ->
        val x = i % fw; val y = i / fw
        if (button && x in bx until bx + 30 && y in by until by + 20) {
            if ((x / 5 + y / 5) % 2 == 0) 0xF0F0F0 else 0x2040C0
        } else {
            val g = 60 + (x * 7 + y * 13) % 40
            (g shl 16) or (g shl 8) or g
        }
    })

    private fun flat(c: Int) = ScreenFrame(fw, fh, IntArray(fw * fh) { c })

    @Test fun cutCentersOnTouch() {
        val a = Anchor.cut(frame(80, 100), 190f, 220f, screenW, screenH)
        assertNotNull(a)
        assertEquals(Anchor.SIDE, a!!.tw)
        assertTrue(a.ready)
        assertFalse(a.colorOnly)
        // Center of the picture is the touch point (in screen pixels).
        assertEquals(190, a.x + a.w / 2, 2)
        assertEquals(220, a.y + a.h / 2, 2)
    }

    private fun assertEquals(want: Int, got: Int, tol: Int) =
        assertTrue("want $want got $got", kotlin.math.abs(want - got) <= tol)

    @Test fun cutNearEdgeStaysInside() {
        val a = Anchor.cut(frame(0, 0), 0f, 0f, screenW, screenH)!!
        assertTrue(a.x >= 0 && a.y >= 0)
        assertTrue(a.x / 2 + a.tw <= fw && a.y / 2 + a.th <= fh)
    }

    @Test fun sameScreenIsPresent() {
        val f = frame(80, 100)
        val a = Anchor.cut(f, 190f, 220f, screenW, screenH)!!
        assertTrue(Anchor.present(f, a))
    }

    @Test fun screenNotReadyIsNotPresent() {
        val a = Anchor.cut(frame(80, 100), 190f, 220f, screenW, screenH)!!
        assertFalse(Anchor.present(frame(80, 100, button = false), a))
    }

    @Test fun smallShiftIsStillPresent() {
        val a = Anchor.cut(frame(80, 100), 190f, 220f, screenW, screenH)!!
        assertTrue(Anchor.present(frame(84, 103), a))
    }

    @Test fun farMovedIsNotPresent() {
        val a = Anchor.cut(frame(80, 100), 190f, 220f, screenW, screenH)!!
        assertFalse(Anchor.present(frame(150, 250), a))
    }

    @Test fun flatAreaUsesColor() {
        val a = Anchor.cut(flat(0xE03030), 100f, 100f, screenW, screenH)!!
        assertTrue(a.colorOnly)
        assertTrue(Anchor.present(flat(0xE03030), a))
        assertFalse(Anchor.present(flat(0x3030E0), a))
    }

    @Test fun otherScreenSizeDoesNotBlock() {
        val a = Anchor.cut(frame(80, 100), 190f, 220f, screenW, screenH)!!
        assertTrue(Anchor.present(ScreenFrame(fh, fw, IntArray(fw * fh)), a))
    }

    @Test fun programWaitsOnlyWhenSmartWaitIsOn() {
        val g = RecGesture.tap(10f, 10f, 0)
        g.anchor = Anchor.cut(frame(80, 100), 190f, 220f, screenW, screenH)
        val rec = Recording("id", "r", 0, mutableListOf(g))
        assertNotNull(Program(rec).anchorOf(g))
        rec.smartWait = false
        assertNull(Program(rec).anchorOf(g))
    }

    @Test fun anchorKeptByShiftAndScale() {
        val g = RecGesture.tap(10f, 10f, 0)
        g.anchor = Anchor.cut(frame(80, 100), 190f, 220f, screenW, screenH)
        assertNotNull(g.shifted(3f, 3f).anchor)
        val rec = Recording("id", "r", 0, mutableListOf(g)).apply { this.screenW = 400; this.screenH = 600 }
        assertNotNull(rec.scaledTo(800, 1200).gestures[0].anchor)
    }
}
