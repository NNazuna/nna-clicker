package com.nnazuna.nnaclicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorCheckTest {

    /** Half-resolution frame of [w]x[h] filled with [bg], with a [c] box at (bx, by) size bw x bh. */
    private fun frame(w: Int, h: Int, bg: Int, c: Int, bx: Int, by: Int, bw: Int, bh: Int) =
        ScreenFrame(w, h, IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            if (x in bx until bx + bw && y in by until by + bh) c else bg
        })

    /** Color step for the area at full-res (40,40) size 20x20 on a 200x200 screen. */
    private fun step(color: Int, threshold: Float = 0.88f) = ImageStep(
        0, null, x = 40, y = 40, w = 20, h = 20, screenW = 200, screenH = 200,
        tw = 10, th = 10, tpl = IntArray(100) { color }, threshold = threshold, colorOnly = true,
    )

    @Test fun sameColorMatchesAndTapsCenter() {
        val m = ImageMatcher.find(frame(100, 100, 0x000000, 0xFF2020, 20, 20, 10, 10), step(0xFF2020))
        assertNotNull(m)
        assertEquals(50, m!!.x)
        assertEquals(50, m.y)
    }

    @Test fun slightlyShiftedColorStillMatches() {
        // A see-through panel over a changing background moves the color a little.
        assertNotNull(ImageMatcher.find(frame(100, 100, 0, 0xF03530, 20, 20, 10, 10), step(0xFF2020)))
    }

    @Test fun differentColorDoesNotMatch() {
        val d = ImageMatcher.Diag()
        assertNull(ImageMatcher.find(frame(100, 100, 0, 0x20A040, 20, 20, 10, 10), step(0xFF2020), 0f, d))
        assertTrue(d.best in 0f..0.88f)
    }

    @Test fun averagingIgnoresAFewNoisyPixels() {
        val f = frame(100, 100, 0, 0xFF2020, 20, 20, 10, 10)
        f.rgb[25 * 100 + 25] = 0xFFFFFF
        f.rgb[22 * 100 + 27] = 0x000000
        assertNotNull(ImageMatcher.find(f, step(0xFF2020)))
    }

    @Test fun mapsToAnotherScreenSize() {
        // Same layout on a screen twice as large: the box is at (40,40) size 20 in the half-res frame.
        assertNotNull(ImageMatcher.find(frame(200, 200, 0, 0xFF2020, 40, 40, 20, 20), step(0xFF2020)))
    }
}
