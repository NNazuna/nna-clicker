package com.nnazuna.nnaclicker

/**
 * A recording turned into something runnable: the ordered steps, the delay before each
 * one, and the rules for where to go next (labels, jumps, image branches).
 * Shared by both playback engines so they behave the same.
 */
class Program(rec: Recording) {
    /** Steps that can run (image steps without an area are left out). */
    val steps: List<Step> = rec.steps().filter { it !is ImageStep || it.ready }

    /** Delay before step i when reached in order (not after a jump). */
    val gaps: LongArray = LongArray(steps.size) { i ->
        if (i == 0) 0 else (steps[i].at - (steps[i - 1].at + steps[i - 1].duration)).coerceAtLeast(0)
    }

    private val labelIndex: Map<String, Int> = steps.withIndex()
        .filter { (_, s) -> s is FlowStep && s.kind == FlowStep.LABEL }
        .associate { (i, s) -> (s as FlowStep).ref to i }

    /** Jumps taken by each GOTO step since it last fell through. */
    private val jumps = IntArray(steps.size)

    /** The last call to [next] was a jump (so the target runs without its delay). */
    var jumped = false
        private set

    val isEmpty: Boolean get() = steps.isEmpty()

    private val smart = rec.smartWait

    /** Smart recording picture to wait for before gesture [st], or null to touch right away. */
    fun anchorOf(st: RecGesture): ImageStep? = if (smart) st.anchor?.takeIf { it.ready } else null

    /** Touches made after waiting for their screen, and touches not made because it never came. */
    var smartWaited = 0
        private set
    var smartMissed = 0
        private set

    /** Smart wait ended with the screen there; [waited] if it wasn't at first. */
    fun screenFound(waited: Boolean) {
        streak = 0
        if (waited) smartWaited++
    }

    /** Smart wait ended without the screen; the touch is not made. Continue with [recover]. */
    fun screenMissed() { smartMissed++ }

    /** Index to start the first loop at (see [Recording.startAt]). */
    val start: Int = if (rec.startAt < 0) 0 else steps.indexOfFirst { it.at >= rec.startAt }.coerceAtLeast(0)

    /** Recovery rules that have an area (see [Recording.recovery]). */
    val rules: List<ImageStep> = rec.recovery.filter { it.ready }

    private val retries = rec.retries

    /** Loop restarts left in the current outer loop. */
    private var retriesLeft = retries

    /** Recoveries in a row with no image step or touch screen found in between. */
    private var streak = 0

    /** Totals for this run, for the status text. */
    var recovered = 0
        private set
    var restarts = 0
        private set

    /** Something can be done when an image step or smart wait fails: a rule or a restart. */
    val canRecover: Boolean get() = rules.isNotEmpty() || retries > 0

    /** Start of a new outer loop: reset loop counters. */
    fun reset() {
        jumps.fill(0)
        jumped = false
        retriesLeft = retries
        streak = 0
    }

    /**
     * Step [i] (an image step, or a touch whose screen never came) failed and would stop playback. [rule] is the first recovery rule found on
     * the screen (null if none). Returns where to continue, or [STOP].
     * - A rule goes to its label, or tries step [i] again. After [MAX_STREAK] rules in a row with no
     *   image step found in between, rules are treated as not helping.
     * - Otherwise the loop restarts from its first step while restarts are left.
     */
    fun recover(i: Int, rule: ImageStep?): Int {
        if (rule != null && streak < MAX_STREAK) {
            streak++
            recovered++
            val idx = rule.foundGoto?.let { labelIndex[it] }
            jumped = true
            return idx ?: i
        }
        if (retriesLeft > 0 && steps.isNotEmpty()) {
            retriesLeft--
            restarts++
            streak = 0
            jumps.fill(0)
            jumped = true
            return 0
        }
        jumped = false
        return STOP
    }

    private fun to(label: String?, fallback: Int): Int {
        val idx = label?.let { labelIndex[it] }
        jumped = idx != null
        return idx ?: fallback
    }

    /**
     * Index of the step to run after step [i]. [found] is the image result for image steps.
     * Returns [steps].size at the end of the recording and [STOP] to stop playback.
     */
    fun next(i: Int, found: Boolean = true): Int {
        jumped = false
        return when (val st = steps[i]) {
            is ImageStep -> when {
                found -> { streak = 0; to(st.foundGoto, i + 1) }
                st.onTimeout == ImageStep.ON_TIMEOUT_STOP -> STOP
                st.onTimeout == ImageStep.ON_TIMEOUT_GOTO -> to(st.failGoto, i + 1)
                else -> i + 1
            }
            is FlowStep -> when (st.kind) {
                FlowStep.STOP -> STOP
                FlowStep.GOTO -> {
                    if (st.count == 0 || jumps[i] < st.count) {
                        val t = to(st.ref, i + 1)
                        if (jumped) jumps[i]++
                        t
                    } else {
                        jumps[i] = 0
                        i + 1
                    }
                }
                else -> i + 1
            }
            else -> i + 1
        }
    }

    /** Random wait for a WAIT step, in ms. */
    fun waitMs(st: FlowStep, rnd: java.util.Random): Long =
        if (st.maxMs <= st.minMs) st.minMs else st.minMs + (rnd.nextDouble() * (st.maxMs - st.minMs)).toLong()

    companion object {
        const val STOP = -1

        /** Pause after a recovery, so a closed popup or a new screen can settle. */
        const val RECOVER_PAUSE_MS = 800L

        /** Recoveries in a row before rules count as not helping. */
        const val MAX_STREAK = 10

        /** Error text when an image step stops playback; [RecorderService] reads the numbers back. */
        fun notFoundText(stepIndex: Int, st: ImageStep, best: Float): String {
            val need = (st.threshold * 100).toInt()
            val closest = (best * 100).toInt()
            return if (best >= 0) "Image not found at step ${stepIndex + 1} (closest $closest%, needs $need%). Playback stopped."
            else "Image not found at step ${stepIndex + 1}. Playback stopped."
        }

        /** Error text when smart wait stops playback, in the same form as [notFoundText]. */
        fun screenMissingText(stepIndex: Int, a: ImageStep, best: Float, captured: Boolean): String {
            val n = stepIndex + 1
            val sec = Anchor.TIMEOUT_MS / 1000
            if (!captured) return "Couldn't check the screen for step $n: screenshots failed for $sec s. Not tapped, playback stopped."
            val match = if (best >= 0) " (closest ${(best * 100).toInt()}%, needs ${(a.threshold * 100).toInt()}%)" else ""
            return "The screen for step $n didn't show up within $sec s$match. Not tapped, playback stopped."
        }

        /** Tries to capture the screen for the recovery rules; a single capture can fail (rate limit). */
        const val RULE_CAPTURES = 5

        /** Steps that take no time; a loop of only these gets a short pause so it can't spin the CPU. */
        fun isInstant(s: Step) = s is FlowStep && s.kind in INSTANT

        private val INSTANT = setOf(FlowStep.LABEL, FlowStep.GOTO, FlowStep.STOP)
    }
}
