package app.streamnest

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import androidx.media3.common.Player
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.GaussianBlur
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.net.Uri
import java.io.File

/** True GPU preview for supported color controls. Full export still uses FFmpeg.
 * Unsupported FFmpeg-only effects require the short rendered preview instead.
 */
@OptIn(UnstableApi::class)
private fun previewColorEffects(
    brightness: Float,
    contrast: Float,
    saturation: Float,
    temperature: Float,
    tint: Float,
    effect: String,
    rotation: Int,
    flipHorizontal: Boolean,
    flipVertical: Boolean,
    cropAspect: String,
): List<Effect> {
    val effects = mutableListOf<Effect>()
    if (rotation % 360 != 0 || flipHorizontal || flipVertical) {
        effects += ScaleAndRotateTransformation.Builder()
            .setRotationDegrees(-rotation.toFloat())
            .setScale(if (flipHorizontal) -1f else 1f, if (flipVertical) -1f else 1f)
            .build()
    }
    val aspect = when (cropAspect) {
        "9:16" -> 9f / 16f
        "16:9" -> 16f / 9f
        "1:1" -> 1f
        "4:5" -> 4f / 5f
        else -> null
    }
    if (aspect != null) {
        effects += Presentation.createForAspectRatio(aspect, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
    }
    if (effect == "Monochrome") effects += RgbFilter.createGrayscaleFilter()
    if (effect == "Soft Glow") effects += GaussianBlur(1.25f)
    if (brightness != 0f) effects += Brightness(brightness.coerceIn(-0.3f, 0.3f))
    if (contrast != 1f) effects += Contrast((contrast - 1f).coerceIn(-0.4f, 0.5f))
    if (saturation != 1f) effects += HslAdjustment.Builder()
        .adjustSaturation(((saturation - 1f) * 100f).coerceIn(-100f, 80f)).build()
    if (temperature != 0f || tint != 0f) effects += RgbAdjustment.Builder()
        .setRedScale((1f + temperature.coerceIn(-0.5f, 0.5f) * 0.4f).coerceAtLeast(0.1f))
        .setGreenScale((1f + tint.coerceIn(-0.5f, 0.5f) * 0.4f).coerceAtLeast(0.1f))
        .setBlueScale((1f - temperature.coerceIn(-0.5f, 0.5f) * 0.4f).coerceAtLeast(0.1f))
        .build()
    return effects
}

@Composable
@OptIn(UnstableApi::class)
internal fun LiveColorVideoPreview(
    file: File,
    brightness: Float,
    contrast: Float,
    saturation: Float,
    temperature: Float,
    tint: Float,
    effect: String,
    modifier: Modifier = Modifier,
    seekSeconds: Double = 0.0,
    onPosition: (Double, Boolean) -> Unit = { _, _ -> },
    volume: Float = 1f,
    rotation: Int = 0,
    flipHorizontal: Boolean = false,
    flipVertical: Boolean = false,
    cropAspect: String = "Original",
    playbackSpeed: Float = 1f,
) {
    val context = LocalContext.current
    val player = remember(file.absolutePath) {
        ExoPlayer.Builder(context).build().apply {
            setVideoEffects(previewColorEffects(brightness, contrast, saturation, temperature, tint, effect, rotation, flipHorizontal, flipVertical, cropAspect))
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            prepare()
            playWhenReady = false
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    val latestOnPosition = rememberUpdatedState(onPosition)
    LaunchedEffect(player, seekSeconds) {
        val desired = (seekSeconds.coerceAtLeast(0.0) * 1000.0).toLong()
        if (kotlin.math.abs(player.currentPosition - desired) > 120L) player.seekTo(desired)
    }
    LaunchedEffect(player, volume) { player.volume = volume.coerceIn(0f, 2f) }
    LaunchedEffect(player, playbackSpeed) { player.setPlaybackSpeed(playbackSpeed.coerceIn(.25f, 4f)) }
    LaunchedEffect(player) {
        while (true) {
            latestOnPosition.value(player.currentPosition / 1000.0, player.isPlaying)
            delay(150)
        }
    }
    LaunchedEffect(player, brightness, contrast, saturation, temperature, tint, effect, rotation, flipHorizontal, flipVertical, cropAspect) {
        player.setVideoEffects(previewColorEffects(brightness, contrast, saturation, temperature, tint, effect, rotation, flipHorizontal, flipVertical, cropAspect))
    }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = true
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                this.player = player
            }
        },
        update = { it.player = player },
        modifier = modifier.fillMaxWidth().height(190.dp)
            .clip(RoundedCornerShape(16.dp)).background(Color.Black),
    )
}


/** Playback-synchronised second video layer. Never imports the overlay's audio. */
@Composable
@OptIn(UnstableApi::class)
internal fun LivePipVideoPreview(
    file: File,
    sourcePositionSeconds: Double,
    playing: Boolean,
    startSeconds: Double,
    endSeconds: Double?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val player = remember(file.absolutePath) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            volume = 0f
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    val visible = sourcePositionSeconds >= startSeconds &&
        (endSeconds == null || sourcePositionSeconds < endSeconds)
    LaunchedEffect(player, sourcePositionSeconds, playing, visible, startSeconds) {
        if (!visible) {
            player.pause()
        } else {
            val duration = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
            val desired = ((sourcePositionSeconds - startSeconds).coerceAtLeast(0.0) * 1000.0).toLong() % duration
            if (kotlin.math.abs(player.currentPosition - desired) > 250L) player.seekTo(desired)
            player.playWhenReady = playing
        }
    }
    if (visible) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    this.player = player
                }
            },
            update = { it.player = player },
            modifier = modifier.background(Color.Black)
        )
    }
}

/** Separate music track: local, synchronised, and volume adjustable in live preview. */
@Composable
internal fun LiveMusicPreview(
    file: File,
    sourcePositionSeconds: Double,
    playing: Boolean,
    startSeconds: Double,
    volume: Float,
    endSeconds: Double? = null,
) {
    val context = LocalContext.current
    val player = remember(file.absolutePath) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, sourcePositionSeconds, startSeconds, endSeconds, playing, volume) {
        val active = sourcePositionSeconds >= startSeconds &&
            (endSeconds == null || sourcePositionSeconds < endSeconds)
        player.volume = volume.coerceIn(0f, 1f)
        if (!active) {
            player.pause()
        } else {
            val duration = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
            val desired = ((sourcePositionSeconds - startSeconds) * 1000.0).toLong().coerceAtLeast(0L) % duration
            if (kotlin.math.abs(player.currentPosition - desired) > 300L) player.seekTo(desired)
            player.playWhenReady = playing
        }
    }
}
