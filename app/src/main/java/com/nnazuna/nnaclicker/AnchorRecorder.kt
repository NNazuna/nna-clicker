package com.nnazuna.nnaclicker

/**
 * Smart recording in Shizuku mode. There the touch reaches the app right away, so a screenshot
 * taken after it could already show the next screen. Instead the screen is captured all the time
 * while no finger is down, and each touch gets its picture from the last frame finished before it.
 *
 * Not thread safe; the caller locks. All times are in ms on the same clock as the touch events.
 */
class AnchorRecorder(private val screenW: Int, private val screenH: Int) {

    private class Shot(val start: Long, val end: Long, val frame: ScreenFrame)

    private class Down(val time: Long, var anchor: ImageStep?)

    private var last: Shot? = null
    private var beforeLast: Shot? = null
    private var lastUp = Long.MIN_VALUE

    /** One entry per gesture, in order. */
    private val downs = mutableListOf<Down>()

    /** A finger is down: capturing can rest. */
    @Volatile var touching = false
        private set

    /** First finger of a gesture went down at screen point ([x], [y]). */
    fun onDown(time: Long, x: Float, y: Float) {
        touching = true
        val shots = listOfNotNull(last, beforeLast)
        // Only frames begun after the previous touch ended; an older one may show the screen before it.
        val spaced = lastUp == Long.MIN_VALUE || time - lastUp >= Anchor.MIN_GAP_MS
        val shot = if (spaced) shots.firstOrNull { it.end <= time && it.start >= lastUp } else null
        val d = Down(time, shot?.let { Anchor.cut(it.frame, x, y, screenW, screenH) })
        downs.add(d)
        // The reader can be a little behind: the frame under way at the touch may be here already.
        last?.let { check(d, it) }
    }

    /** All fingers are up again. */
    fun onUp(time: Long) {
        touching = false
        lastUp = time
    }

    /** A screen capture that ran from [start] to [end]. */
    fun onFrame(start: Long, end: Long, frame: ScreenFrame) {
        // Rotated since recording started: touch points and frame no longer line up.
        if (frame.w != screenW / ImageMatcher.SCALE || frame.h != screenH / ImageMatcher.SCALE) {
            last = null; beforeLast = null
            return
        }
        val s = Shot(start, end, frame)
        beforeLast = last
        last = s
        downs.lastOrNull()?.let { check(it, s) }
    }

    /**
     * [s] was being taken when [d] happened. If it looks different, the screen was just changing and
     * the picture may be of the old one. No picture is better than waiting for a wrong one.
     */
    private fun check(d: Down, s: Shot) {
        val a = d.anchor ?: return
        if (s.start <= d.time && s.end > d.time && !Anchor.present(s.frame, a)) d.anchor = null
    }

    /** Hand the pictures to the recorded [gestures] (same order as the [onDown] calls). */
    fun attachTo(gestures: List<RecGesture>) {
        gestures.forEachIndexed { i, g -> g.anchor = downs.getOrNull(i)?.anchor }
    }
}
