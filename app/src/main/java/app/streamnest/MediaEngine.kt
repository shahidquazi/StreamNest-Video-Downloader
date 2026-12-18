package app.streamnest

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaCodecInfo
import android.net.Uri
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun copyPickedVideo(context: Context, uri: Uri, destination: File): File = withContext(Dispatchers.IO) {
    destination.parentFile?.mkdirs()
    context.contentResolver.openInputStream(uri).use { input ->
        requireNotNull(input) { "The selected video could not be opened." }.use { source ->
            destination.outputStream().use { sink -> source.copyTo(sink) }
        }
    }
    destination
}

internal suspend fun fetchVideo(url: String, folder: File, stem: String, concurrentFragments: Int = 2, onProgress: (Float) -> Unit): File {
    require(url.startsWith("https://") || url.startsWith("http://")) { "Enter a valid https:// or http:// link." }
    folder.mkdirs()
    val outputPattern = File(folder, "$stem.%(ext)s").absolutePath
    val request = YoutubeDLRequest(url.trim()).apply {
        addOption("-o", outputPattern)
        addOption("--no-playlist")
        addOption("--retries", "0")
        addOption("--fragment-retries", "0")
        addOption("--concurrent-fragments", concurrentFragments.coerceIn(1, 4).toString())
        addOption("-f", "bestvideo+bestaudio/best")
        addOption("--merge-output-format", "mp4")
    }
    withContext(Dispatchers.IO) {
        val diagnostic = java.util.concurrent.atomic.AtomicReference("")
        var retries = 0
        while (true) {
            try {
                YoutubeDL.getInstance().execute(request, callback = { percent, _, line ->
                    if (DownloaderDiagnostics.classify(line) != DownloadIssue.OTHER) diagnostic.set(line)
                    onProgress(percent.coerceIn(0f, 100f))
                })
                break
            } catch (error: Exception) {
                val message = diagnostic.get().ifBlank { error.localizedMessage.orEmpty() }
                if (retries >= 1 || !DownloaderDiagnostics.mayAutoRetry(DownloaderDiagnostics.classify(message))) {
                    throw IllegalStateException(message, error)
                }
                retries++
                delay(3000)
            }
        }
    }
    return folder.listFiles()?.filter { it.isFile && it.nameWithoutExtension == stem && it.extension.lowercase() in listOf("mp4", "webm", "mkv", "mov") }?.maxByOrNull { it.lastModified() }
        ?: throw IllegalStateException("Download finished without a video file.")
}

/**
 * Checks the container's actual encoded tracks, not its .mp4 extension.
 * Android's extractor recognizes AVC + AAC on supported Android versions.
 * This is a structural check, not a substitute for testing CapCut itself.
 */
internal fun verifyEditorCompatibleMp4(file: File, requireAudio: Boolean) {
    require(file.exists() && file.length() >= 4096L) { "MP4 output is empty or incomplete." }
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        var avc = false
        var aac = false
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime == "video/avc") avc = true
            if (mime == "audio/mp4a-latm") aac = true
        }
        check(avc) { "MP4 verification failed: expected H.264/AVC video." }
        check(!requireAudio || aac) { "MP4 verification failed: expected AAC audio." }
    } finally {
        extractor.release()
    }
}

/**
 * Fast stream-copy is allowed only when the existing MP4 contains an ordinary
 * 8-bit AVC profile, AAC audio (when requested) and approximately CFR timestamps.
 * Uncertain formats fall back to transcode for a conservative CapCut export.
 */
private fun isSafeForFastRemux(input: File, keepAudio: Boolean): Boolean = runCatching {
    if (input.extension.lowercase(Locale.US) != "mp4") return@runCatching false
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(input.absolutePath)
        var videoTrack = -1
        var audioMime: String? = null
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/") && audioMime == null) audioMime = mime
            if (mime == "video/avc" && videoTrack < 0) {
                val width = fmt.getInteger(MediaFormat.KEY_WIDTH)
                val height = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                if (width !in 2..3840 || height !in 2..2160) return@runCatching false
                if (!fmt.containsKey(MediaFormat.KEY_PROFILE)) return@runCatching false
                val profile = fmt.getInteger(MediaFormat.KEY_PROFILE)
                val ordinary = setOf(
                    MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
                    MediaCodecInfo.CodecProfileLevel.AVCProfileMain,
                    MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                )
                if (profile !in ordinary) return@runCatching false
                videoTrack = i
            }
        }
        if (videoTrack < 0) return@runCatching false
        if (keepAudio && audioMime != null && audioMime != "audio/mp4a-latm") return@runCatching false
        extractor.selectTrack(videoTrack)
        val gaps = mutableListOf<Long>()
        var previous = -1L
        repeat(120) {
            val pts = extractor.sampleTime
            if (pts < 0L) return@repeat
            if (previous >= 0) {
                val delta = pts - previous
                if (delta <= 0) return@runCatching false
                gaps += delta
            }
            previous = pts
            if (!extractor.advance()) return@repeat
        }
        if (gaps.size < 8) return@runCatching false
        val average = gaps.average()
        val tolerance = maxOf(2500.0, average * 0.15)
        gaps.all { kotlin.math.abs(it - average) <= tolerance }
    } finally {
        extractor.release()
    }
}.getOrDefault(false)

// Normalize the actual streams, not just the filename/container.
internal suspend fun normalizeForEditors(input: File, keepAudio: Boolean, preferFastRemux: Boolean = false, onProgress: (Float) -> Unit): File {
    val target = File(input.parentFile, input.nameWithoutExtension + ".mp4")
    val temp = File(input.parentFile, input.nameWithoutExtension + ".compat.tmp.mp4")
    val expectsAudio = keepAudio && hasAudio(input)
    val standardTail = listOf("-map_metadata", "-1", "-avoid_negative_ts", "make_zero",
        "-movflags", "+faststart", temp.absolutePath)
    val common = listOf("-hide_banner", "-y", "-fflags", "+genpts", "-i", input.absolutePath,
        "-map", "0:v:0")
    val remuxArgs = common + (if (keepAudio) listOf("-map", "0:a:0?", "-c:a", "copy") else listOf("-an")) +
        listOf("-c:v", "copy") + standardTail
    val encodeArgs = common + listOf("-vf",
        "scale=trunc(iw/2)*2:trunc(ih/2)*2,setsar=1,fps=30,format=yuv420p",
        "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
        "-profile:v", "high", "-tag:v", "avc1") +
        (if (keepAudio) listOf("-map", "0:a:0?", "-c:a", "aac",
            "-profile:a", "aac_low", "-ar", "48000", "-ac", "2", "-b:a", "192k")
        else listOf("-an")) + standardTail

    try {
        var converted = false
        if (preferFastRemux && isSafeForFastRemux(input, keepAudio)) {
            try {
                runFfmpeg(remuxArgs.toTypedArray(), temp, mediaDuration(input), onProgress)
                verifyEditorCompatibleMp4(temp, expectsAudio)
                converted = true
            } catch (_: Exception) {
                temp.delete()
                // The original media is still intact; try the full compatibility transcode.
            }
        }
        if (!converted) {
            runFfmpeg(encodeArgs.toTypedArray(), temp, mediaDuration(input), onProgress)
            verifyEditorCompatibleMp4(temp, expectsAudio)
        }
        check(temp.renameTo(target)) { "Could not finalize compatible MP4." }
        if (input != target) input.delete()
        return target
    } finally {
        temp.delete()
    }
}

internal suspend fun mergeBlackTextOverVideo(
    background: File,
    voiceAndText: File,
    destination: File,
    overlayColor: String,
    backgroundVolume: Double,
    voiceVolume: Double,
    onProgress: (Float) -> Unit,
): Unit {
    val bgAudio = hasAudio(background)
    val voiceAudio = hasAudio(voiceAndText)
    val args = mutableListOf("-hide_banner", "-y", "-stream_loop", "-1", "-i", background.absolutePath, "-i", voiceAndText.absolutePath,
        "-filter_complex", mergeFilter(overlayColor, bgAudio, voiceAudio, backgroundVolume, voiceVolume))
    args += listOf("-map", "[v]")
    if (bgAudio && voiceAudio) args += listOf("-map", "[a]")
    else if (bgAudio) args += listOf("-map", "[bgA]")
    else if (voiceAudio) args += listOf("-map", "[voiceA]")
    else args += listOf("-an")
    args += listOf("-shortest")
    val audioArgs = if (bgAudio || voiceAudio) listOf("-c:a", "aac", "-profile:a", "aac_low", "-ar", "48000", "-ac", "2", "-b:a", "160k") else emptyList()
    val muxArgs = listOf("-movflags", "+faststart", destination.absolutePath)
    val duration = mediaDuration(voiceAndText)
    duration?.takeIf { it > 0.0 }?.let { seconds -> args += listOf("-t", String.format(Locale.US, "%.3f", seconds)) }
    try {
        runFfmpeg((args + listOf("-c:v", "h264_mediacodec", "-b:v", "8M", "-g", "60", "-r", "30", "-pix_fmt", "yuv420p") + audioArgs + muxArgs).toTypedArray(), destination, duration, onProgress)
    } catch (hardwareError: Exception) {
        destination.delete()
        runFfmpeg((args + listOf("-c:v", "libx264", "-preset", "ultrafast", "-crf", "24", "-maxrate", "8M", "-bufsize", "16M", "-r", "30", "-pix_fmt", "yuv420p") + audioArgs + muxArgs).toTypedArray(), destination, duration, onProgress)
    }
}

private fun mergeFilter(color: String, bgAudio: Boolean, voiceAudio: Boolean, bgVolume: Double, voiceVolume: Double): String {
    val recolor = when (color) {
        "White" -> "lutrgb=r=255:g=255:b=255,"
        "Gold" -> "lutrgb=r=255:g=191:b=36,"
        "Cyan" -> "lutrgb=r=46:g=225:b=255,"
        "Pink" -> "lutrgb=r=255:g=96:b=183,"
        else -> ""
    }
    var graph = "[0:v]scale=720:1280:force_original_aspect_ratio=increase,crop=720:1280,setsar=1[bg];" +
        "[1:v]scale=720:1280:force_original_aspect_ratio=decrease,pad=720:1280:(ow-iw)/2:(oh-ih)/2,setsar=1,format=rgba," +
        "colorkey=0x000000:0.12:0.08,${recolor}setpts=PTS-STARTPTS[fg];" +
        "[bg][fg]overlay=0:0:shortest=1,format=yuv420p[v]"
    if (bgAudio) graph += ";[0:a:0]volume=${bgVolume.coerceIn(0.0, 2.0)}[bgA]"
    if (voiceAudio) graph += ";[1:a:0]volume=${voiceVolume.coerceIn(0.0, 2.0)}[voiceA]"
    if (bgAudio && voiceAudio) graph += ";[bgA][voiceA]amix=inputs=2:duration=longest:dropout_transition=2[a]"
    return graph
}

/** MediaMetadataRetriever.close() is API 29; release() supports minSdk 24. */
internal fun <T> readMediaMetadata(file: File, block: (MediaMetadataRetriever) -> T): T {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.absolutePath)
        return block(retriever)
    } finally {
        retriever.release()
    }
}

private fun hasAudio(file: File): Boolean = runCatching {
    readMediaMetadata(file) { retriever -> retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes" }
}.getOrDefault(false)

private fun mediaDuration(file: File): Double? = runCatching {
    readMediaMetadata(file) { retriever -> retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDouble()?.div(1000.0) }
}.getOrNull()

/** Independent positioned video overlay in a multitrack sequence. */
internal data class VideoOverlayLayer(
    val id: String,
    val path: String,
    val x: Double = 0.70,
    val y: Double = 0.07,
    val width: Double = 0.28,
    val startSeconds: Double = 0.0,
    val endSeconds: Double? = null,
    val xFrames: List<TimelineKeyframe> = emptyList(),
)

internal data class EditSettings(
    val startSeconds: Double,
    val endSeconds: Double?,
    val rotation: Int,
    val flipHorizontal: Boolean,
    val flipVertical: Boolean,
    val mute: Boolean,
    val brightness: Double,
    val contrast: Double,
    val saturation: Double,
    val sharpen: Double,
    val cropAspect: String,
    val patchRegion: Boolean,
    val regionX: Double,
    val regionY: Double,
    val regionWidth: Double,
    val regionHeight: Double,
    val outputHeight: Int,
    val speed: Double = 1.0,
    val crf: Int = 24,
    val overlayText: String = "",
    val overlayColor: String = "white",
    val overlaySize: Int = 36,
    val overlayPosition: String = "Bottom",
    val overlayStart: Double = 0.0,
    val overlayEnd: Double? = null,
    val denoise: Boolean = false,
    val vignette: Boolean = false,
    val outputFps: Int = 30,
    val audioVolume: Double = 1.0,
    val fadeInSeconds: Double = 0.0,
    val temperature: Double = 0.0,
    val tint: Double = 0.0,
    val gamma: Double = 1.0,
    val effect: String = "None",
    val overlayFont: String = "Sans",
    val stabilize: Boolean = false,
    val interpolateFrames: Boolean = false,
    val videoFadeInSeconds: Double = 0.0,
    val videoFadeOutSeconds: Double = 0.0,
    val endBrightnessKeyframe: Double? = null,
    val brightnessFrames: List<TimelineKeyframe> = emptyList(),
    val musicPath: String? = null,
    val musicVolume: Double = 0.55,
    val musicStartSeconds: Double = 0.0,
    val volumeFrames: List<TimelineKeyframe> = emptyList(),
    val pictureInPicturePath: String? = null,
    val pictureInPictureX: Double = 0.68,
    val pictureInPictureY: Double = 0.05,
    val pictureInPictureWidth: Double = 0.30,
    val pictureInPictureStartSeconds: Double = 0.0,
    val pictureInPictureEndSeconds: Double? = null,
    val extraVideoOverlays: List<VideoOverlayLayer> = emptyList(),
    val musicEndSeconds: Double? = null,
    val pictureInPictureXFrames: List<TimelineKeyframe> = emptyList(),
)

internal suspend fun editVideo(input: File, output: File, settings: EditSettings, onProgress: (Float) -> Unit) {
    EditorValidation.validateTrim(settings.startSeconds, settings.endSeconds, mediaDuration(input))
    require(settings.speed.isFinite() && settings.speed in 0.25..4.0) { "Invalid playback speed." }
    val filters = mutableListOf<String>()
    // Apply the selected region to the original orientation, before rotation/flips.
    // This makes the preview's rectangle correspond to the source pixels.
    if (settings.patchRegion) {
        val w = settings.regionWidth.coerceIn(0.05, 0.45)
        val h = settings.regionHeight.coerceIn(0.05, 0.45)
        val (frameWidth, frameHeight) = videoDimensions(input)
        val boxWidth = (frameWidth * w).toInt().coerceIn(2, frameWidth.coerceAtLeast(2))
        val boxHeight = (frameHeight * h).toInt().coerceIn(2, frameHeight.coerceAtLeast(2))
        val x = (frameWidth * settings.regionX.coerceIn(0.0, 1.0 - w)).toInt().coerceIn(0, frameWidth - boxWidth)
        val y = (frameHeight * settings.regionY.coerceIn(0.0, 1.0 - h)).toInt().coerceIn(0, frameHeight - boxHeight)
        filters += "delogo=x=$x:y=$y:w=$boxWidth:h=$boxHeight:show=0"
    }
    when ((settings.rotation % 360 + 360) % 360) {
        90 -> filters += "transpose=clock"
        180 -> filters += "hflip,vflip"
        270 -> filters += "transpose=cclock"
    }
    if (settings.flipHorizontal) filters += "hflip"
    if (settings.flipVertical) filters += "vflip"
    // Two-point brightness keyframes are evaluated on every decoded frame.
    // The interpolation runs over the source trim span, before speed adjustment.
    val brightnessAnimationDuration = settings.endSeconds?.minus(settings.startSeconds)
        ?: mediaDuration(input)?.minus(settings.startSeconds)
    if (settings.brightnessFrames.isNotEmpty() && brightnessAnimationDuration != null && brightnessAnimationDuration > 0.001) {
        val expression = BrightnessTimeline.ffmpegExpression(settings.brightnessFrames,
            settings.startSeconds, settings.startSeconds + brightnessAnimationDuration, settings.brightness)
        filters += "eq=brightness='$expression':contrast=${settings.contrast}:saturation=${settings.saturation}:eval=frame"
    } else if (settings.endBrightnessKeyframe != null && brightnessAnimationDuration != null && brightnessAnimationDuration > 0.001) {
        val from = settings.brightness.coerceIn(-0.3, 0.3)
        val to = settings.endBrightnessKeyframe.coerceIn(-0.3, 0.3)
        val delta = to - from
        val duration = String.format(Locale.US, "%.6f", brightnessAnimationDuration)
        filters += "eq=brightness='${from}+${delta}*min(t\\,${duration})/${duration}':contrast=${settings.contrast}:saturation=${settings.saturation}:eval=frame"
    } else if (settings.brightness != 0.0 || settings.contrast != 1.0 || settings.saturation != 1.0) {
        filters += "eq=brightness=${settings.brightness}:contrast=${settings.contrast}:saturation=${settings.saturation}"
    }
    if (settings.temperature != 0.0 || settings.tint != 0.0) {
        val warmth = settings.temperature.coerceIn(-0.5, 0.5)
        val green = settings.tint.coerceIn(-0.5, 0.5)
        filters += "colorbalance=rm=${warmth}:gm=${green}:bm=${-warmth}"
    }
    if (settings.gamma != 1.0) filters += "eq=gamma=${settings.gamma.coerceIn(0.5, 1.8)}"
    when (settings.effect) {
        "Monochrome" -> filters += "hue=s=0"
        "Soft Glow" -> filters += "gblur=sigma=1.25,eq=brightness=0.03:saturation=1.10"
        "Film Grain" -> filters += "noise=alls=12:allf=t+u"
        else -> Unit
    }
    if (settings.stabilize) {
        // FFmpeg's built-in single-pass translational deshake filter. May crop edges.
        filters += "deshake=rx=16:ry=16:edge=mirror"
    }
    if (settings.denoise) filters += "hqdn3d=3:2:4:3"
    if (settings.sharpen > 0.0) filters += "unsharp=5:5:${settings.sharpen.coerceIn(0.0, 1.0)}:5:5:0.0"
    if (settings.vignette) filters += "vignette=PI/6"
    when (settings.cropAspect) {
        "9:16" -> filters += "crop='min(iw,ih*0.5625)':'min(ih,iw*1.7778)'"
        "16:9" -> filters += "crop='min(iw,ih*1.7778)':'min(ih,iw*0.5625)'"
        "1:1" -> filters += "crop='min(iw,ih)':'min(iw,ih)'"
        "4:5" -> filters += "crop='min(iw,ih*0.8)':'min(ih,iw*1.25)'"
    }
    val overlayTextFile = if (settings.overlayText.isNotBlank()) {
        File(output.parentFile ?: input.parentFile, output.nameWithoutExtension + ".overlay.txt").also {
            it.writeText(settings.overlayText.take(140).replace("\r", " ").replace("\n", " "), Charsets.UTF_8)
        }
    } else null
    if (overlayTextFile != null) {
        // Using textfile avoids broken escaping of apostrophes, commas, colons and Unicode.
        // The expansion=none option keeps percent signs and %{...} literally.
        val textX = when (settings.overlayPosition) {
            "Left" -> "18"
            "Right" -> "w-text_w-18"
            else -> "(w-text_w)/2"
        }
        val textY = when (settings.overlayPosition) {
            "Top" -> "24"
            "Center", "Left", "Right" -> "(h-text_h)/2"
            else -> "h-text_h-35"
        }
        val color = when (settings.overlayColor.lowercase(Locale.US)) {
            "black", "yellow", "cyan", "red", "white" -> settings.overlayColor.lowercase(Locale.US)
            else -> "white"
        }
        val timeConstraint = settings.overlayEnd?.let { "*lt(t,${it.coerceAtLeast(settings.overlayStart + 0.1)})" } ?: ""
        val candidates = when (settings.overlayFont) {
            "Bold" -> listOf("/system/fonts/Roboto-Bold.ttf", "/system/fonts/Roboto-Regular.ttf")
            "Serif" -> listOf("/system/fonts/NotoSerif-Regular.ttf", "/system/fonts/Roboto-Regular.ttf")
            "Mono" -> listOf("/system/fonts/DroidSansMono.ttf", "/system/fonts/Roboto-Regular.ttf")
            else -> listOf("/system/fonts/Roboto-Regular.ttf")
        }
        val installedFont = candidates.firstOrNull { File(it).exists() }
        val fontOption = installedFont?.let { ":fontfile='${it}'" }.orEmpty()
        val escapedPath = overlayTextFile.absolutePath.replace("\\", "\\\\").replace(":", "\\:").replace("'", "\\'")
        filters += "drawtext=textfile='${escapedPath}'${fontOption}:expansion=none:fontcolor=${color}:fontsize=${settings.overlaySize.coerceIn(16, 96)}:borderw=2:bordercolor=black:x=${textX}:y=${textY}:enable='gte(t,${settings.overlayStart.coerceAtLeast(0.0)})${timeConstraint}'"
    }
    if (settings.outputHeight > 0) filters += "scale=-2:${settings.outputHeight}"
    if (settings.speed != 1.0) filters += "setpts=PTS/${settings.speed}"
    if (settings.interpolateFrames) {
        // Optical flow smooths motion; some footage can show interpolation artifacts.
        filters += "minterpolate=fps=60:mi_mode=mci"
    }
    filters += "scale=trunc(iw/2)*2:trunc(ih/2)*2,setsar=1,fps=${EditorValidation.outputFrameRate(settings.outputFps, settings.interpolateFrames)},format=yuv420p"
    val sourceDuration = settings.endSeconds?.minus(settings.startSeconds)
        ?: mediaDuration(input)?.minus(settings.startSeconds)
    val finishedDuration = sourceDuration?.div(settings.speed.coerceAtLeast(0.1))
    if (settings.videoFadeInSeconds > 0.0) {
        val fade = settings.videoFadeInSeconds.coerceIn(0.0, 5.0)
        filters += "fade=t=in:st=0:d=${fade}"
    }
    if (settings.videoFadeOutSeconds > 0.0 && finishedDuration != null && finishedDuration > 0.1) {
        val fade = settings.videoFadeOutSeconds.coerceIn(0.0, minOf(5.0, finishedDuration / 2.0))
        filters += "fade=t=out:st=${(finishedDuration - fade).coerceAtLeast(0.0)}:d=${fade}"
    }
    val music = settings.musicPath?.takeIf { it.isNotBlank() }?.let(::File)
    require(music == null || (music.isFile && music.length() > 512)) {
        "Background audio file is missing or incomplete."
    }
    val overlays = buildList {
        settings.pictureInPicturePath?.takeIf { it.isNotBlank() }?.let { path ->
            add(VideoOverlayLayer(
                "pip-video", path,
                settings.pictureInPictureX, settings.pictureInPictureY,
                settings.pictureInPictureWidth,
                settings.pictureInPictureStartSeconds, settings.pictureInPictureEndSeconds,
                settings.pictureInPictureXFrames
            ))
        }
        addAll(settings.extraVideoOverlays)
    }
    require(overlays.size <= 4) { "A maximum of 4 independent video overlay layers is supported." }
    require(overlays.map { it.id }.distinct().size == overlays.size) { "Duplicate overlay track." }
    overlays.forEach { layer ->
        val media = File(layer.path)
        require(media.isFile && media.length() > 4096L) {
            "Overlay video is missing: ${layer.id}"
        }
    }
    val hasOriginalAudio = !settings.mute && hasAudio(input)
    val args = mutableListOf("-hide_banner", "-y")
    if (settings.startSeconds > 0.0)
        args += listOf("-ss", String.format(Locale.US, "%.3f", settings.startSeconds))
    settings.endSeconds?.let { end ->
        args += listOf("-t", String.format(Locale.US, "%.3f", end - settings.startSeconds))
    }
    args += listOf("-i", input.absolutePath)
    overlays.forEach { args += listOf("-stream_loop", "-1", "-i", it.path) }
    val musicInputIndex = 1 + overlays.size
    if (music != null) args += listOf("-stream_loop", "-1", "-i", music.absolutePath)
    val videoGraph = if (overlays.isEmpty()) null else buildString {
        append("[0:v:0]${filters.joinToString(",")}[base_0]")
        overlays.forEachIndexed { index, layer ->
            val inputIndex = index + 1
            val x = layer.x.coerceIn(0.0, 0.9)
            val y = layer.y.coerceIn(0.0, 0.9)
            val width = layer.width.coerceIn(0.10, 0.75)
            val begin = layer.startSeconds.coerceAtLeast(0.0)
            val finish = layer.endSeconds?.coerceAtLeast(begin + 0.1)
            val enable = if (finish == null) "gte(t\\,${begin})" else
                "between(t\\,${begin}\\,${finish})"
            val xExpression = if (layer.xFrames.isNotEmpty() && sourceDuration != null && sourceDuration > 0.001) {
                BrightnessTimeline.ffmpegExpression(layer.xFrames, settings.startSeconds,
                    settings.startSeconds + sourceDuration, x, minimum = 0.0, maximum = 0.9,
                    timeScale = 1.0 / settings.speed)
            } else x.toString()
            append(";[${inputIndex}:v:0]setpts=PTS-STARTPTS,format=rgba[overlay_source_${index}]")
            append(";[overlay_source_${index}][base_${index}]scale2ref=")
            append("w=main_w*${width}:h=ow/mdar[overlay_scaled_${index}][base_reference_${index}]")
            append(";[base_reference_${index}][overlay_scaled_${index}]overlay=")
            append("x='(W-w)*(${xExpression})':y=(H-h)*${y}:eof_action=pass:enable='${enable}'")
            append(if (index == overlays.lastIndex) "[v_final]" else "[base_${index+1}]")
        }
    }
    if (videoGraph == null) {
        args += listOf("-vf", filters.joinToString(","), "-map", "0:v:0")
    } else {
        args += listOf("-map", "[v_final]")
    }
    args += listOf("-c:v", "libx264", "-preset", "ultrafast", "-crf", settings.crf.toString())
    val sourceAudioFilters = mutableListOf<String>()
    if (settings.speed != 1.0) sourceAudioFilters += "atempo=${settings.speed}"
    if (hasOriginalAudio && settings.volumeFrames.isNotEmpty() &&
        sourceDuration != null && sourceDuration > 0.001) {
        val expr = BrightnessTimeline.ffmpegExpression(
            settings.volumeFrames, settings.startSeconds,
            settings.startSeconds + sourceDuration, settings.audioVolume,
            minimum = 0.0, maximum = 2.0, timeScale = 1.0 / settings.speed)
        sourceAudioFilters += "volume='$expr':eval=frame"
    } else if (settings.audioVolume != 1.0) {
        sourceAudioFilters += "volume=${settings.audioVolume.coerceIn(0.0, 2.0)}"
    }
    if (settings.fadeInSeconds > 0.0)
        sourceAudioFilters += "afade=t=in:st=0:d=${settings.fadeInSeconds.coerceIn(0.0, 5.0)}"

    when {
        music != null -> {
            val bgDelayMillis = (settings.musicStartSeconds.coerceIn(0.0, 3600.0) * 1000.0).toLong()
            val musicDuration = settings.musicEndSeconds?.let { end ->
                (end - settings.musicStartSeconds).coerceAtLeast(0.1)
            }
            val musicTrim = musicDuration?.let { ",atrim=duration=${it}" }.orEmpty()
            val bgFilter = "[${musicInputIndex}:a:0]aresample=48000,volume=${settings.musicVolume.coerceIn(0.0, 2.0)}" +
                musicTrim + ",adelay=${bgDelayMillis}:all=1[music]"
            val audioGraph = if (hasOriginalAudio) {
                val source = (sourceAudioFilters + "aresample=48000").joinToString(",")
                "[0:a:0]${source}[original];${bgFilter};" +
                    "[original][music]amix=inputs=2:duration=longest:dropout_transition=0[mixed_audio]"
            } else {
                bgFilter.replace("[music]", "[mixed_audio]")
            }
            args += listOf("-filter_complex",
                listOfNotNull(videoGraph, audioGraph).joinToString(";"), "-map", "[mixed_audio]",
                "-c:a", "aac", "-profile:a", "aac_low",
                "-ar", "48000", "-ac", "2", "-b:a", "192k")
            // An endlessly looped music track must not extend export beyond the video.
            args += listOf("-shortest")
            finishedDuration?.takeIf { it > 0.0 }?.let {
                args += listOf("-t", String.format(Locale.US, "%.3f", it))
            }
        }
        !hasOriginalAudio -> args += "-an"
        else -> {
            args += listOf("-map", "0:a:0", "-c:a", "aac",
                "-profile:a", "aac_low", "-ar", "48000", "-ac", "2", "-b:a", "160k")
            if (sourceAudioFilters.isNotEmpty())
                args += listOf("-af", sourceAudioFilters.joinToString(","))
        }
    }
    if (videoGraph != null && music == null) {
        args += listOf("-filter_complex", videoGraph!!)
    }
    args += listOf("-movflags", "+faststart", output.absolutePath)
    try {
        runFfmpeg(args.toTypedArray(), output, settings.endSeconds?.minus(settings.startSeconds)?.div(settings.speed), onProgress)
        verifyEditorCompatibleMp4(output, requireAudio = hasOriginalAudio || music != null)
    } catch (e: Exception) {
        output.delete()
        throw e
    } finally {
        overlayTextFile?.delete()
    }
}

private fun videoDimensions(file: File): Pair<Int, Int> = readMediaMetadata(file) { retriever ->
    val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
    val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
    require(width > 0 && height > 0) { "Could not read the selected video's frame size." }
    // FFmpeg auto-rotates camera videos using the file's display rotation metadata.
    // delogo runs on those displayed pixels, not the encoded raw orientation.
    val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
    if (rotation % 180 != 0) height to width else width to height
}

private suspend fun runFfmpeg(
    args: Array<String>,
    output: File,
    durationSeconds: Double?,
    onProgress: (Float) -> Unit,
) = suspendCancellableCoroutine<Unit> { continuation ->
    output.parentFile?.mkdirs()
    try {
        FFmpegKit.executeWithArgumentsAsync(args, { session ->
            val returnCode = session.returnCode
            if (ReturnCode.isSuccess(returnCode)) {
                val hasVideoOutput = output.exists() && output.length() > 4096L && runCatching {
                    readMediaMetadata(output) { retriever -> retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes" }
                }.getOrDefault(false)
                if (hasVideoOutput) { if (continuation.isActive) continuation.resume(Unit) }
                else { output.delete(); if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Export finished without a playable video track.")) }
            }
            else {
                output.delete()
                val details = session.output.orEmpty().lineSequence().filter { it.contains("Error", true) || it.contains("Invalid", true) }.toList().takeLast(3).joinToString(" ")
                val message = if (details.isBlank()) "Media processing failed (${returnCode?.value ?: "unknown"})." else details.take(240)
                if (continuation.isActive) continuation.resumeWithException(IllegalStateException(message))
            }
        }, null, { stats ->
            if (durationSeconds != null && durationSeconds > 0.0) {
                onProgress((stats.time / 1000.0 / durationSeconds * 100.0).toFloat().coerceIn(0f, 99.5f))
            }
        })
        continuation.invokeOnCancellation { FFmpegKit.cancel() }
    } catch (e: Exception) {
        output.delete()
        if (continuation.isActive) continuation.resumeWithException(e)
    }
}
