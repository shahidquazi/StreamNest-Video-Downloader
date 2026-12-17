package app.streamnest

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.coroutineContext

/**
 * Applies genuine LaMa neural inpainting to every sampled frame, then encodes a
 * separately saved MP4. This is a CPU-heavy offline export, not a realtime effect.
 * Sampling at 12 fps trades speed against motion smoothness. Static backgrounds
 * generally look better; moving shots may show temporal flicker.
 */
private suspend fun runAiFfmpeg(args: List<String>, stage: String): Unit =
    suspendCancellableCoroutine { continuation ->
        try {
            FFmpegKit.executeWithArgumentsAsync(args.toTypedArray(), { session ->
                if (ReturnCode.isSuccess(session.returnCode)) {
                    if (continuation.isActive) continuation.resume(Unit)
                } else if (continuation.isActive) {
                    continuation.resumeWithException(IllegalStateException(
                        "$stage failed: ${session.output.orEmpty().takeLast(180)}"
                    ))
                }
            }, null, null)
            continuation.invokeOnCancellation { FFmpegKit.cancel() }
        } catch (error: Exception) {
            if (continuation.isActive) continuation.resumeWithException(error)
        }
    }

internal suspend fun neuralInpaintVideo(
    input: File,
    modelFile: File,
    output: File,
    selectionX: Double,
    selectionY: Double,
    selectionWidth: Double,
    selectionHeight: Double,
    onProgress: (Float) -> Unit,
) = withContext(Dispatchers.IO) {
    require(input.isFile && input.length() > 4096L) { "Choose an existing video first." }
    require(modelFile.isFile && modelFile.length() > 10_000_000L) { "Import the supported LaMa model first." }
    require(selectionWidth in 0.01..0.5 && selectionHeight in 0.01..0.5) {
        "Select a smaller region to inpaint."
    }
    val folder = File(output.parentFile, "ai-temp-${System.nanoTime()}").apply { mkdirs() }
    val sourceFrames = File(folder, "source").apply { mkdirs() }
    val readyFrames = File(folder, "ready").apply { mkdirs() }
    val duration = readMediaMetadata(input) {
        it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toDoubleOrNull()?.div(1000.0)
    } ?: throw IllegalArgumentException("Unable to determine source duration.")
    require(duration <= 180.0) {
        "AI frame-by-frame export currently supports clips up to 3 minutes. Trim the video first."
    }
    // Keep enough room for extracted frames + painted frames + encoded MP4.
    // Refuse before allocating a large amount of temporary disk space.
    val estimatedBytes = kotlin.math.ceil(duration * 12.0).toLong() * 600_000L + 120_000_000L
    require(folder.usableSpace > estimatedBytes) {
        "Not enough free storage for AI processing. Free storage or trim the video."
    }
    output.parentFile?.mkdirs()
    output.delete()
    try {
        // Extract 12 fps with original display aspect ratio, max 512 pixels per side.
        val extract = listOf("-hide_banner", "-y", "-i", input.absolutePath,
            "-vf", "fps=12,scale=512:512:force_original_aspect_ratio=decrease",
            "-vsync", "0", File(sourceFrames, "frame_%06d.png").absolutePath)
        runAiFfmpeg(extract, "AI frame extraction")
        val frames = sourceFrames.listFiles().orEmpty().sortedBy { it.name }
        check(frames.isNotEmpty()) { "No video frames were extracted." }
        onProgress(6f)
        LaMaInpaint(modelFile).use { neural ->
            frames.forEachIndexed { index, frameFile ->
                coroutineContext.ensureActive()
                val bitmap = BitmapFactory.decodeFile(frameFile.absolutePath)
                    ?: throw IllegalStateException("Could not decode video frame ${index + 1}")
                val corrected = neural.inpaint(bitmap, selectionX, selectionY,
                    selectionWidth, selectionHeight)
                val target = File(readyFrames, frameFile.name)
                target.outputStream().use { stream ->
                    check(corrected.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                        "Could not write AI-corrected frame."
                    }
                }
                bitmap.recycle()
                corrected.recycle()
                frameFile.delete()
                onProgress(6f + (index + 1) * 82f / frames.size)
            }
        }
        coroutineContext.ensureActive()
        // Speed up 12 fps AI frames to 30 fps CFR output while preserving audio
        // from the original source, using normal editor-compatible codecs.
        val encode = listOf("-hide_banner", "-y", "-framerate", "12",
            "-i", File(readyFrames, "frame_%06d.png").absolutePath,
            "-i", input.absolutePath, "-map", "0:v:0", "-map", "1:a:0?",
            "-vf", "fps=30,scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
            "-profile:v", "high", "-tag:v", "avc1",
            "-c:a", "aac", "-profile:a", "aac_low", "-b:a", "160k",
            "-ar", "48000", "-ac", "2",
            "-shortest", "-movflags", "+faststart", output.absolutePath)
        runAiFfmpeg(encode, "AI video encoding")
        verifyEditorCompatibleMp4(output, requireAudio = false)
        onProgress(100f)
    } catch (e: Exception) {
        output.delete()
        throw e
    } finally {
        folder.deleteRecursively()
    }
}
