package com.zaircut.core.speed

/**
 * Variable speed ("speed ramping"). A curve is a list of points over the normalized source range
 * (t in [0, 1]) with a speed multiplier. Speed is linearly interpolated between points.
 *
 * Output (timeline) time is the integral of 1/speed over source time, so changing the curve changes
 * the clip length. The same integration is used for preview, export and the timeline, which keeps
 * them in sync.
 */
object SpeedCurve {

    data class Point(val t: Float, val speed: Float)

    const val MIN_SPEED = 0.1f
    const val MAX_SPEED = 100f
    private const val STEPS = 400

    /** Built-in presets, similar in spirit to common mobile editors (own values). */
    val PRESETS: Map<String, List<Point>> = linkedMapOf(
        "montage" to listOf(Point(0f, 1f), Point(0.2f, 4f), Point(0.45f, 0.5f), Point(0.55f, 0.5f), Point(0.8f, 4f), Point(1f, 1f)),
        "hero" to listOf(Point(0f, 2f), Point(0.35f, 2f), Point(0.5f, 0.3f), Point(0.65f, 2f), Point(1f, 2f)),
        "bullet" to listOf(Point(0f, 3f), Point(0.4f, 3f), Point(0.5f, 0.2f), Point(0.6f, 3f), Point(1f, 3f)),
        "jump_cut" to listOf(Point(0f, 1f), Point(0.3f, 1f), Point(0.35f, 6f), Point(0.65f, 6f), Point(0.7f, 1f), Point(1f, 1f)),
        "flash_in" to listOf(Point(0f, 5f), Point(0.3f, 1f), Point(1f, 1f)),
        "flash_out" to listOf(Point(0f, 1f), Point(0.7f, 1f), Point(1f, 5f)),
        "ramp_up" to listOf(Point(0f, 0.5f), Point(1f, 3f)),
        "ramp_down" to listOf(Point(0f, 3f), Point(1f, 0.5f)),
    )

    fun normalize(points: List<Point>): List<Point> {
        if (points.isEmpty()) return points
        val sorted = points
            .map { Point(it.t.coerceIn(0f, 1f), it.speed.coerceIn(MIN_SPEED, MAX_SPEED)) }
            .sortedBy { it.t }
            .toMutableList()
        if (sorted.first().t > 0f) sorted.add(0, Point(0f, sorted.first().speed))
        if (sorted.last().t < 1f) sorted.add(Point(1f, sorted.last().speed))
        return sorted
    }

    fun speedAt(t: Float, points: List<Point>): Float {
        val p = normalize(points)
        if (p.isEmpty()) return 1f
        if (t <= p.first().t) return p.first().speed
        for (i in 1 until p.size) {
            val a = p[i - 1]
            val b = p[i]
            if (t <= b.t) {
                val span = b.t - a.t
                if (span <= 0f) return b.speed
                val f = (t - a.t) / span
                return a.speed + (b.speed - a.speed) * f
            }
        }
        return p.last().speed
    }

    /** Cumulative output time table: out[i] = output time at source fraction i/STEPS. */
    private fun cumulative(sourceDurationUs: Long, points: List<Point>): DoubleArray {
        val out = DoubleArray(STEPS + 1)
        val ds = sourceDurationUs.toDouble() / STEPS
        var prevInv = 1.0 / speedAt(0f, points)
        for (i in 1..STEPS) {
            val inv = 1.0 / speedAt(i.toFloat() / STEPS, points)
            out[i] = out[i - 1] + ds * (prevInv + inv) / 2.0
            prevInv = inv
        }
        return out
    }

    fun outputDurationUs(sourceDurationUs: Long, points: List<Point>): Long {
        if (sourceDurationUs <= 0L) return 0L
        return cumulative(sourceDurationUs, points)[STEPS].toLong()
    }

    /** Inverse mapping: output offset -> source offset. */
    fun outputToSourceUs(outputUs: Long, sourceDurationUs: Long, points: List<Point>): Long {
        if (sourceDurationUs <= 0L) return 0L
        val table = cumulative(sourceDurationUs, points)
        val target = outputUs.toDouble().coerceIn(0.0, table[STEPS])
        var lo = 0
        var hi = STEPS
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (table[mid] <= target) lo = mid else hi = mid
        }
        val span = table[hi] - table[lo]
        val f = if (span <= 0.0) 0.0 else (target - table[lo]) / span
        val ds = sourceDurationUs.toDouble() / STEPS
        return ((lo + f) * ds).toLong().coerceIn(0L, sourceDurationUs)
    }

    /** Forward mapping: source offset -> output offset. */
    fun sourceToOutputUs(sourceUs: Long, sourceDurationUs: Long, points: List<Point>): Long {
        if (sourceDurationUs <= 0L) return 0L
        val table = cumulative(sourceDurationUs, points)
        val pos = sourceUs.toDouble() / sourceDurationUs * STEPS
        val i = pos.toInt().coerceIn(0, STEPS - 1)
        val f = pos - i
        return (table[i] + (table[i + 1] - table[i]) * f).toLong()
    }

    /**
     * Piecewise-constant approximation used by the render engine (Media3 SpeedProvider).
     * Each segment's speed is chosen so the segment output length equals the exact integral, so the
     * total duration matches [outputDurationUs] exactly (up to rounding).
     */
    data class Segment(val sourceStartUs: Long, val sourceEndUs: Long, val speed: Float)

    fun segments(sourceDurationUs: Long, points: List<Point>, count: Int = 32): List<Segment> {
        if (sourceDurationUs <= 0L) return emptyList()
        val table = cumulative(sourceDurationUs, points)
        val result = ArrayList<Segment>(count)
        for (k in 0 until count) {
            val i0 = k * STEPS / count
            val i1 = (k + 1) * STEPS / count
            val s0 = sourceDurationUs * i0 / STEPS
            val s1 = sourceDurationUs * i1 / STEPS
            val outLen = table[i1] - table[i0]
            val speed = if (outLen <= 0.0) 1f else ((s1 - s0) / outLen).toFloat().coerceIn(MIN_SPEED, MAX_SPEED)
            result.add(Segment(s0, s1, speed))
        }
        return result
    }

    /** Sub-curve for a split clip, covering source fractions [from, to] of the original. */
    fun slice(points: List<Point>, from: Float, to: Float): List<Point> {
        if (points.size < 2 || to <= from) return points
        val inner = normalize(points).filter { it.t > from && it.t < to }
        val all = listOf(Point(from, speedAt(from, points))) + inner + listOf(Point(to, speedAt(to, points)))
        return all.map { Point((it.t - from) / (to - from), it.speed) }
    }
}
