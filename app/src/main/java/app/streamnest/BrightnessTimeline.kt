package app.streamnest

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Compiles an ordered set of source-time keyframes into an FFmpeg eq expression.
 * Each ramp clamps to 0..1; multiple ramps compose into piecewise linear interpolation.
 * Timestamps are transformed to the selected trim's local timeline.
 */
internal object BrightnessTimeline {
    private fun number(value: Double): String = String.format(Locale.US, "%.6f", value)

    fun interpolate(keyframes: List<TimelineKeyframe>, time: Double, default: Double): Double {
        val frames = keyframes.sortedBy { it.timeSeconds }
        if (frames.isEmpty()) return default
        if (time <= frames.first().timeSeconds) return frames.first().value
        if (time >= frames.last().timeSeconds) return frames.last().value
        val rightIndex = frames.indexOfFirst { time <= it.timeSeconds }
        val l = frames[rightIndex - 1]
        val r = frames[rightIndex]
        val fraction = (time - l.timeSeconds) / (r.timeSeconds - l.timeSeconds)
        return l.value + (r.value - l.value) * fraction
    }

    fun ffmpegExpression(
        keyframes: List<TimelineKeyframe>,
        startSeconds: Double,
        endSeconds: Double,
        default: Double,
        minimum: Double = -0.3,
        maximum: Double = 0.3,
        timeScale: Double = 1.0,
    ): String {
        require(endSeconds > startSeconds && startSeconds >= 0)
        require(minimum <= maximum && timeScale > 0.0 && timeScale.isFinite())
        val valid = keyframes.sortedBy { it.timeSeconds }
        require(valid.size <= 64) { "A maximum of 64 brightness keyframes is supported." }
        val active = listOf(TimelineKeyframe(0.0, interpolate(valid, startSeconds, default))) +
            valid.filter { it.timeSeconds > startSeconds && it.timeSeconds < endSeconds }
                .map { TimelineKeyframe((it.timeSeconds - startSeconds) * timeScale, it.value) } +
            TimelineKeyframe((endSeconds - startSeconds) * timeScale, interpolate(valid, endSeconds, default))
        val points = active.distinctBy { number(it.timeSeconds) }
        var expression = number(points.first().value.coerceIn(minimum, maximum))
        for (i in 1 until points.size) {
            val earlier = points[i - 1]
            val later = points[i]
            val duration = later.timeSeconds - earlier.timeSeconds
            val delta = later.value.coerceIn(minimum, maximum) - earlier.value.coerceIn(minimum, maximum)
            if (duration < 0.0001 || abs(delta) < 0.000001) continue
            // Escaped commas survive FFmpeg's filtergraph parser.
            val ramp = "min(1\\,max(0\\,(t-${number(earlier.timeSeconds)})/${number(max(duration, 0.0001))}))"
            expression += "+(${number(delta)})*$ramp"
        }
        return expression
    }
}
