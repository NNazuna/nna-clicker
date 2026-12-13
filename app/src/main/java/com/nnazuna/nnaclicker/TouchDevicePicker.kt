package com.nnazuna.nnaclicker

/**
 * Picks the real finger touchscreen from `getevent -pl` output.
 * Some devices (e.g. Samsung tablets) list a keyboard-cover touchpad or a pen digitizer
 * before the screen, and those also report ABS_MT_POSITION_X/Y, so the first match is not enough.
 */
object TouchDevicePicker {

    data class Candidate(
        val path: String,
        val name: String,
        val minX: Int, val maxX: Int,
        val minY: Int, val maxY: Int,
        val direct: Boolean,
    )

    private val GOOD = listOf("touchscreen", "touch_screen", "touch-screen", "_ts", "touch_dev", "tsp")
    private val BAD = listOf("touchpad", "trackpad", "pen", "stylus", "wacom", "mouse", "keyboard")

    fun parse(text: String): List<Candidate> {
        val out = ArrayList<Candidate>()
        val rangeRe = Regex("min (-?\\d+), max (-?\\d+)")
        var path: String? = null
        var name = ""
        var x: Pair<Int, Int>? = null
        var y: Pair<Int, Int>? = null
        var direct = false
        fun flush() {
            val p = path ?: return
            val xx = x ?: return
            val yy = y ?: return
            out += Candidate(p, name, xx.first, xx.second, yy.first, yy.second, direct)
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.startsWith("add device")) {
                flush()
                path = line.substringAfter(": ").trim()
                name = ""; x = null; y = null; direct = false
                continue
            }
            if (line.startsWith("name:")) {
                name = line.substringAfter("name:").trim().trim('"')
                continue
            }
            if (line.contains("INPUT_PROP_DIRECT")) direct = true
            val m = rangeRe.find(line) ?: continue
            val range = Pair(m.groupValues[1].toInt(), m.groupValues[2].toInt())
            if (line.contains("ABS_MT_POSITION_X")) x = range
            if (line.contains("ABS_MT_POSITION_Y")) y = range
        }
        flush()
        return out
    }

    fun score(c: Candidate): Int {
        val n = c.name.lowercase()
        var s = 0
        if (GOOD.any { n.contains(it) }) s += 10
        if (BAD.any { n.contains(it) }) s -= 20
        if (c.direct) s += 5
        return s
    }

    /** Highest score wins; ties keep the order getevent listed them in. */
    fun pick(candidates: List<Candidate>): Candidate? =
        candidates.withIndex().maxWithOrNull(
            compareBy<IndexedValue<Candidate>> { score(it.value) }.thenByDescending { it.index }
        )?.value

    fun pick(text: String): Candidate? = pick(parse(text))
}
