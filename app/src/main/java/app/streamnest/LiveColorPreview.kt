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
): List<Effect> {
    val effects = mutableListOf<Effect>()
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
) {
    val context = LocalContext.current
    val player = remember(file.absolutePath) {
        ExoPlayer.Builder(context).build().apply {
            setVideoEffects(previewColorEffects(brightness, contrast, saturation, temperature, tint, effect))
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            prepare()
            playWhenReady = false
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, brightness, contrast, saturation, temperature, tint, effect) {
        player.setVideoEffects(previewColorEffects(brightness, contrast, saturation, temperature, tint, effect))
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
