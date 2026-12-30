package com.nnazuna.nnaclicker

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Smart recording. While recording, a small picture around each touch is kept (the screen just
 * before the touch reached the app). While playing, the recorded delay is still waited, and then
 * playback also waits until that picture is back at its spot before touching. A slow phone or a
 * slow connection then no longer makes a touch land on a screen that hasn't appeared yet.
 */
object Anchor {
    /** Side of the picture in frame pixels (frames are half resolution, so 96 screen px). */
    const val SIDE = 48

    /** How far the picture may have moved, in frame pixels. */
    const val MARGIN = 12

    /** Wait this long for the screen; after that the touch is not made and recovery runs, or playback stops. */
    const val TIMEOUT_MS = 8_000L

    /** Touches closer together than this are a fast sequence; they get no picture. */
    const val MIN_GAP_MS = 300L

    /** Gray spread below this means a flat area; it is compared by color instead of shape. */
    private const val FLAT_STD = 6f

    /** Frame pixels kept clear of the screen edges (the red recording border is drawn there). */
    private const val EDGE = 4

    const val SHAPE_THRESHOLD = 0.75f
    const val COLOR_THRESHOLD = 0.90f

    /**
     * Picture around screen point ([sx], [sy]) cut from [f], which is a half-resolution frame of a
     * [screenW]x[screenH] screen. Null when the frame is too small.
     */
    fun cut(f: ScreenFrame, sx: Float, sy: Float, screenW: Int, screenH: Int): ImageStep? {
        val s = ImageMatcher.SCALE
        val side = min(SIDE, min(f.w, f.h) - 2 * EDGE)
        if (side < 8) return null
        val x0 = ((sx / s).toInt() - side / 2).coerceIn(EDGE, f.w - EDGE - side)
        val y0 = ((sy / s).toInt() - side / 2).coerceIn(EDGE, f.h - EDGE - side)
        val tpl = IntArray(side * side) { i -> f.rgb[(y0 + i / side) * f.w + x0 + i % side] }
        val flat = grayStd(tpl) < FLAT_STD
        return ImageStep(
            at = 0, snap = null,
            x = x0 * s, y = y0 * s, w = side * s, h = side * s,
            screenW = screenW, screenH = screenH,
            tw = side, th = side, tpl = tpl,
            threshold = if (flat) COLOR_THRESHOLD else SHAPE_THRESHOLD,
            colorOnly = flat,
        )
    }

    /** The picture can be checked on [f] (same screen size and orientation as when recorded). */
    fun usable(a: ImageStep, f: ScreenFrame): Boolean =
        a.ready && a.screenW / ImageMatcher.SCALE == f.w && a.screenH / ImageMatcher.SCALE == f.h

    /** The picture is on [f] at (or a few pixels from) its recorded spot. */
    fun present(f: ScreenFrame, a: ImageStep, dim: Float = 0f, diag: ImageMatcher.Diag? = null): Boolean {
        if (!usable(a, f)) return true
        if (a.colorOnly) return ImageMatcher.findColor(f, a, dim, diag) != null
        val s = ImageMatcher.SCALE
        val tx = a.x / s; val ty = a.y / s
        val region = intArrayOf(
            max(0, tx - MARGIN), max(0, ty - MARGIN),
            min(f.w, tx + a.tw + MARGIN), min(f.h, ty + a.th + MARGIN),
        )
        return ImageMatcher.find(f, a.tpl, a.tw, a.th, region, a.threshold, dim, diag) != null
    }

    private fun grayStd(px: IntArray): Float {
        if (px.isEmpty()) return 0f
        var sum = 0.0; var sq = 0.0
        for (c in px) { val g = ImageMatcher.gray(c).toDouble(); sum += g; sq += g * g }
        val mean = sum / px.size
        return sqrt(max(0.0, sq / px.size - mean * mean)).toFloat()
    }
}

/**
 * Smart wait for one touch, shared by both playback engines: give it a screen capture now and then
 * and it says whether to touch, keep waiting, or give up. Times are in ms on any steady clock.
 */
class AnchorWait(private val a: ImageStep, now: Long, private val dim: Float = 0f) {
    enum class Result { TOUCH, WAIT, MISSED }

    private var deadline = now + Anchor.TIMEOUT_MS

    /** The screen was seen without the picture, so the touch really had to wait. */
    var waited = false
        private set

    /** Closest match so far (0..1), or -1 when nothing could be compared. */
    var best = -1f
        private set

    /** At least one screen capture worked. */
    var captured = false
        private set

    /** Time spent paused doesn't count. */
    fun extend(ms: Long) { deadline += ms }

    /** [frame] is null when the capture failed: that says nothing about the screen, so try again. */
    fun check(frame: ScreenFrame?, now: Long): Result {
        if (frame != null) {
            captured = true
            val d = ImageMatcher.Diag()
            if (Anchor.present(frame, a, dim, d)) return Result.TOUCH
            best = maxOf(best, d.best)
            waited = true
        }
        return if (now >= deadline) Result.MISSED else Result.WAIT
    }

    /** Why step [stepIndex] was not touched. */
    fun missedText(stepIndex: Int): String = Program.screenMissingText(stepIndex, a, best, captured)
}
