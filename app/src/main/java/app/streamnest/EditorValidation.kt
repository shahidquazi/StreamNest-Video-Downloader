package app.streamnest

import kotlin.math.max

/**
 * Timeline rules shared by editor, split/export and preview.
 *
 * Keep validation independent of Android so these cases can run as JVM tests
 * without an emulator or producing an APK.
 */
internal object EditorValidation {
    fun validateTrim(start: Double, end: Double?, sourceDuration: Double? = null) {
        require(start.isFinite() && start >= 0.0) { "Trim start must be zero or more." }
        require(end == null || (end.isFinite() && end > start)) {
            "Trim end must be after trim start."
        }
        if (sourceDuration != null && sourceDuration.isFinite() && sourceDuration > 0.0) {
            require(start < sourceDuration) { "Trim start is beyond the video duration." }
            require(end == null || end <= sourceDuration + 0.10) {
                "Trim end exceeds the video duration."
            }
        }
    }

    fun validateSplit(split: Double, sourceDuration: Double) {
        require(split.isFinite() && sourceDuration.isFinite() && sourceDuration > 0.0) {
            "Invalid split or video duration."
        }
        require(split >= 0.20 && split <= sourceDuration - 0.20) {
            "Split must leave at least 0.2 seconds in each clip."
        }
    }

    fun durationAfterSpeed(start: Double, end: Double, speed: Double): Double {
        require(speed.isFinite() && speed in 0.25..4.0) { "Invalid playback speed." }
        validateTrim(start, end)
        return max(0.0, (end - start) / speed)
    }

    fun outputFrameRate(requestedFps: Int, interpolate: Boolean): Int {
        return if (interpolate) 60 else requestedFps.coerceIn(24, 60)
    }
}
