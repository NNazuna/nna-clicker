package com.nnazuna.nnaclicker

import org.json.JSONObject

/**
 * One stop of playback because of a problem, with the screen at that moment. Or, with [done], a run
 * without a problem in which smart wait had something to do (kept once per recording).
 */
class RunLogEntry(
    val time: Long,
    val recId: String,
    val recName: String,
    /** Step number (1-based) in the editor, or 0 when unknown. */
    val stepNo: Int,
    /** Start time of the image step, to find it again after edits. */
    val stepAt: Long,
    /** Closest match in percent, or -1. */
    val closest: Int,
    /** Match needed in percent, or -1. */
    val need: Int,
    val message: String,
    var shot: String? = null,
    /** Smart wait: touches that waited for their screen, and touches not made because it never came. */
    val waited: Int = 0,
    val missed: Int = 0,
    /** The step is a touch (smart wait), not an image step. */
    val touch: Boolean = false,
    /** The run ended without a problem. */
    val done: Boolean = false,
) {
    /** For example "3 taps waited · 1 not tapped", or empty when smart wait had nothing to do. */
    val smartText: String
        get() = listOfNotNull(
            if (waited > 0) "$waited ${if (waited == 1) "tap" else "taps"} waited" else null,
            if (missed > 0) "$missed not tapped" else null,
        ).joinToString(" · ")

    fun toJson(): JSONObject = JSONObject().apply {
        put("time", time); put("rec", recId); put("name", recName); put("step", stepNo); put("at", stepAt)
        put("closest", closest); put("need", need); put("message", message)
        shot?.let { put("shot", it) }
        if (waited > 0) put("waited", waited)
        if (missed > 0) put("missed", missed)
        if (touch) put("touch", true)
        if (done) put("done", true)
    }

    companion object {
        fun fromJson(o: JSONObject) = RunLogEntry(
            o.optLong("time"), o.optString("rec"), o.optString("name"), o.optInt("step"), o.optLong("at", -1),
            o.optInt("closest", -1), o.optInt("need", -1), o.optString("message"),
            o.optString("shot", "").ifEmpty { null },
            o.optInt("waited"), o.optInt("missed"), o.optBoolean("touch"), o.optBoolean("done"),
        )

        /** Newest first: [e] on top of [old]; a [done] entry replaces the previous one of its recording. */
        fun add(e: RunLogEntry, old: List<RunLogEntry>): List<RunLogEntry> =
            listOf(e) + if (e.done) old.filterNot { it.done && it.recId == e.recId } else old

        /** Reads [InputEngine.smartCounts]. */
        fun parseCounts(s: String): Pair<Int, Int> {
            val n = s.trim().split(" ").map { it.toIntOrNull() ?: 0 }
            return Pair(n.getOrElse(0) { 0 }, n.getOrElse(1) { 0 })
        }

        private val STEP = Regex("step (\\d+)")
        private val CLOSEST = Regex("closest (\\d+)%, needs (\\d+)%")

        /** Step number and match numbers read back from [Program.notFoundText] or [Program.screenMissingText]. */
        fun parse(err: String): Triple<Int, Int, Int> {
            val step = STEP.find(err)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val c = CLOSEST.find(err)
            return Triple(step, c?.groupValues?.get(1)?.toIntOrNull() ?: -1, c?.groupValues?.get(2)?.toIntOrNull() ?: -1)
        }
    }
}
