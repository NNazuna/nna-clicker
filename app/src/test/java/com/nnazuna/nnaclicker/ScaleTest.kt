package com.nnazuna.nnaclicker

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ScaleTest {

    private fun rec(w: Int, h: Int) = Recording("r", "r", 0L, mutableListOf(RecGesture.tap(540f, 1200f))).apply {
        screenW = w; screenH = h
    }

    private fun first(r: Recording) = r.gestures[0].strokes[0].points[0]

    @Test fun sameScreenIsUnchanged() {
        val r = rec(1080, 2400)
        assertSame(r, r.scaledTo(1080, 2400))
    }

    @Test fun unknownSizeIsUnchanged() {
        val r = rec(0, 0)
        assertSame(r, r.scaledTo(720, 1600))
    }

    @Test fun scalesToSmallerScreen() {
        val p = first(rec(1080, 2400).scaledTo(720, 1600))
        assertEquals(360f, p.x, 0.01f)
        assertEquals(800f, p.y, 0.01f)
    }

    @Test fun differentAspectScalesEachAxis() {
        val p = first(rec(1080, 2400).scaledTo(1600, 2560))
        assertEquals(800f, p.x, 0.01f)
        assertEquals(1280f, p.y, 0.01f)
    }

    @Test fun landscapeRecordingOnPortraitSizeSwapsFirst() {
        // Recorded in landscape on 2400x1080; this phone reports 1080x2400 in portrait → same device class, no change.
        val r = Recording("r", "r", 0L, mutableListOf(RecGesture.tap(1200f, 540f))).apply { screenW = 2400; screenH = 1080 }
        val p = first(r.scaledTo(1080, 2400))
        assertEquals(1200f, p.x, 0.01f)
        assertEquals(540f, p.y, 0.01f)
    }

    @Test fun screenSizeSurvivesJson() {
        val back = Recording.fromJson(JSONObject(rec(1080, 2400).toJson().toString()))
        assertEquals(1080, back.screenW)
        assertEquals(2400, back.screenH)
    }
}
