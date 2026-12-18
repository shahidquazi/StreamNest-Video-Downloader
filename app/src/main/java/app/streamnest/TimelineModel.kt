package app.streamnest

import kotlin.math.max

/** Pure Kotlin non-destructive editor timeline. Times are in SOURCE seconds. */
internal enum class TrackType { VIDEO, TEXT, AUDIO, EFFECT }

internal data class TimelineKeyframe(val timeSeconds: Double, val value: Double) {
    init {
        require(timeSeconds.isFinite() && timeSeconds >= 0.0)
        require(value.isFinite())
    }
}

internal data class TimelineClip(
    val id: String,
    val track: TrackType,
    val sourceId: String,
    val inSeconds: Double,
    val durationSeconds: Double,
    val keyframes: List<TimelineKeyframe> = emptyList(),
) {
    init {
        require(id.isNotBlank() && sourceId.isNotBlank())
        require(inSeconds.isFinite() && inSeconds >= 0.0)
        require(durationSeconds.isFinite() && durationSeconds > 0.0)
    }

    val endSeconds get() = inSeconds + durationSeconds

    fun valueAt(time: Double, base: Double): Double {
        val frames = keyframes.sortedBy { it.timeSeconds }
        if (frames.isEmpty()) return base
        if (time <= frames.first().timeSeconds) return frames.first().value
        if (time >= frames.last().timeSeconds) return frames.last().value
        val index = frames.indexOfFirst { it.timeSeconds >= time }
        val left = frames[index - 1]
        val right = frames[index]
        val fraction = (time - left.timeSeconds) / (right.timeSeconds - left.timeSeconds)
        return left.value + (right.value - left.value) * fraction
    }

    fun setKeyframe(time: Double, value: Double): TimelineClip {
        require(time in inSeconds..endSeconds)
        val newKey = TimelineKeyframe(time, value)
        return copy(keyframes = (keyframes.filter { kotlin.math.abs(it.timeSeconds - time) > 0.001 } + newKey)
            .sortedBy { it.timeSeconds })
    }

    fun removeKeyframe(time: Double): TimelineClip =
        copy(keyframes = keyframes.filter { kotlin.math.abs(it.timeSeconds - time) > 0.001 })
}

internal data class TimelineSequence(
    val durationSeconds: Double,
    val clips: List<TimelineClip>,
    val playheadSeconds: Double = 0.0,
) {
    init {
        require(durationSeconds.isFinite() && durationSeconds > 0.0)
        require(playheadSeconds.isFinite() && playheadSeconds in 0.0..durationSeconds)
        require(clips.map { it.id }.distinct().size == clips.size) { "Duplicate clip ID" }
        require(clips.all { it.endSeconds <= durationSeconds + 0.001 }) { "Clip exceeds timeline" }
    }

    fun seek(seconds: Double) = copy(playheadSeconds = seconds.coerceIn(0.0, durationSeconds))

    fun add(clip: TimelineClip): TimelineSequence =
        copy(clips = clips + clip).also { require(clips.none { old -> old.id == clip.id }) }

    fun update(clip: TimelineClip) = copy(clips = clips.map { if (it.id == clip.id) clip else it })

    fun remove(clipId: String) = copy(clips = clips.filterNot { it.id == clipId })

    /**
     * Edit a lane without destructively altering the original media. Keyframes
     * outside the new range are removed; timeline bounds are always enforced.
     */
    fun trim(clipId: String, newStart: Double, newEnd: Double): TimelineSequence {
        val clip = clips.single { it.id == clipId }
        require(newStart.isFinite() && newEnd.isFinite() &&
            newStart >= 0.0 && newEnd <= durationSeconds && newEnd - newStart >= 0.1) {
            "Track trim must leave at least 0.1 seconds inside the timeline."
        }
        return update(clip.copy(inSeconds = newStart, durationSeconds = newEnd - newStart,
            keyframes = clip.keyframes.filter { it.timeSeconds in newStart..newEnd }))
    }

    fun move(clipId: String, newStart: Double): TimelineSequence {
        val clip = clips.single { it.id == clipId }
        require(newStart.isFinite() && newStart >= 0.0 &&
            newStart + clip.durationSeconds <= durationSeconds + 0.00001)
        val shift = newStart - clip.inSeconds
        return update(clip.copy(inSeconds = newStart,
            keyframes = clip.keyframes.map { it.copy(timeSeconds = it.timeSeconds + shift) }))
    }


    fun split(clipId: String, second: Double): TimelineSequence {
        val clip = clips.single { it.id == clipId }
        require(second > clip.inSeconds && second < clip.endSeconds)
        val left = clip.copy(durationSeconds = second - clip.inSeconds,
            keyframes = clip.keyframes.filter { it.timeSeconds <= second })
        val right = clip.copy(id = "${clip.id}-split-${second}", inSeconds = second,
            durationSeconds = clip.endSeconds - second,
            keyframes = clip.keyframes.filter { it.timeSeconds >= second })
        return copy(clips = clips.filterNot { it.id == clip.id } + left + right)
    }

    fun clipsAt(time: Double, type: TrackType): List<TimelineClip> =
        clips.filter { it.track == type && time >= it.inSeconds && time < it.endSeconds }

    companion object {
        fun default(durationSeconds: Double): TimelineSequence {
            val d = max(durationSeconds, 1.0)
            return TimelineSequence(d, listOf(
                TimelineClip("source-video", TrackType.VIDEO, "source", 0.0, d),
                TimelineClip("source-audio", TrackType.AUDIO, "source", 0.0, d),
                TimelineClip("color-effects", TrackType.EFFECT, "brightness", 0.0, d)
            ))
        }
    }
}
