package app.streamnest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runs in the Android emulator and exercises the actual shipped FFmpegKit,
 * MediaMetadataRetriever and MediaExtractor rather than only host FFmpeg.
 */
@RunWith(AndroidJUnit4::class)
class MediaEngineAndroidTest {
    @Test(timeout = 180_000)
    fun pictureInPictureAndAudioExportCanBeDecodedByAndroid() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = File(context.cacheDir, "device-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val source = File(folder, "source.mp4")
            val overlay = File(folder, "overlay.mp4")
            val music = File(folder, "music.wav")
            fun create(args: List<String>, output: File) {
                val result = FFmpegKit.executeWithArguments((args + output.absolutePath).toTypedArray())
                assertTrue("Fixture failed: ${result.output.orEmpty().takeLast(220)}",
                    ReturnCode.isSuccess(result.returnCode) && output.length() > 1024)
            }
            create(listOf("-hide_banner", "-y",
                "-f", "lavfi", "-i", "color=c=blue:s=160x90:r=12:d=1",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=1",
                "-shortest", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                "-c:a", "aac"), source)
            create(listOf("-hide_banner", "-y",
                "-f", "lavfi", "-i", "color=c=yellow:s=64x64:r=12:d=1",
                "-c:v", "libx264", "-pix_fmt", "yuv420p"), overlay)
            create(listOf("-hide_banner", "-y",
                "-f", "lavfi", "-i", "sine=frequency=750:sample_rate=48000:duration=1",
                "-c:a", "pcm_s16le"), music)

            val resultFile = File(folder, "mixed.mp4")
            val options = EditSettings(
                startSeconds = 0.0, endSeconds = 0.9,
                rotation = 0, flipHorizontal = false, flipVertical = false, mute = false,
                brightness = 0.0, contrast = 1.0, saturation = 1.0, sharpen = 0.0,
                cropAspect = "Original", patchRegion = false, regionX = 0.0,
                regionY = 0.0, regionWidth = 0.1, regionHeight = 0.1,
                outputHeight = 0, pictureInPicturePath = overlay.absolutePath,
                musicPath = music.absolutePath,
                pictureInPictureStartSeconds = 0.1,
                pictureInPictureEndSeconds = 0.7,
                pictureInPictureXFrames = listOf(
                    TimelineKeyframe(0.0, 0.1), TimelineKeyframe(0.9, 0.8)),
                extraVideoOverlays = listOf(VideoOverlayLayer(
                    id = "overlay-2", path = overlay.absolutePath,
                    x = 0.2, y = 0.55, width = 0.25,
                    startSeconds = 0.2, endSeconds = 0.7
                )),
                musicEndSeconds = 0.7
            )
            withTimeout(120_000) { editVideo(source, resultFile, options) {} }
            verifyEditorCompatibleMp4(resultFile, requireAudio = true)
            assertTrue(resultFile.length() > 4096)
        } finally {
            folder.deleteRecursively()
        }
    }
}
