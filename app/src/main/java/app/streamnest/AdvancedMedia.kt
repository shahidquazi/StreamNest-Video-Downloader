package app.streamnest

import android.media.MediaMetadataRetriever
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Exports audio without modifying the source. No video track is written. */
internal suspend fun extractAudioTrack(input: File, destination: File, format: String): File = withContext(Dispatchers.IO) {
    require(input.isFile && input.length() > 4096L) { "Choose a valid local video first." }
    require(format in setOf("mp3", "aac", "wav")) { "Audio export format is unsupported." }
    destination.parentFile?.mkdirs()
    val codec = when (format) {
        "mp3" -> listOf("-c:a", "libmp3lame", "-q:a", "2")
        "aac" -> listOf("-c:a", "aac", "-b:a", "192k", "-ar", "48000")
        else -> listOf("-c:a", "pcm_s16le", "-ar", "48000")
    }
    val args = (listOf("-hide_banner", "-y", "-i", input.absolutePath, "-vn", "-map", "0:a:0") + codec + destination.absolutePath).toTypedArray()
    val session = FFmpegKit.executeWithArguments(args)
    if (!ReturnCode.isSuccess(session.returnCode)) {
        destination.delete()
        throw IllegalStateException("Audio extraction failed: " + session.output.orEmpty().takeLast(180))
    }
    val hasAudio = runCatching {
        MediaMetadataRetriever().use { it.setDataSource(destination.absolutePath); it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes" }
    }.getOrDefault(false)
    if (!hasAudio || destination.length() < 1024L) {
        destination.delete()
        throw IllegalStateException("Export finished without a playable audio track.")
    }
    destination
}
