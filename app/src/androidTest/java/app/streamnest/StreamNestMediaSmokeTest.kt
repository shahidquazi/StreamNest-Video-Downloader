package app.streamnest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Android-runtime media regression: these commands use the FFmpeg binaries that
 * ship inside the APK, unlike desktop ffmpeg smoke tests.
 */
@RunWith(AndroidJUnit4::class)
class StreamNestMediaSmokeTest {
    @Test(timeout = 180_000L)
    fun generateAndExportEditorCompatibleMp4() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val folder = File(cache, "media-regression-${System.nanoTime()}").apply { mkdirs() }
        try {
            val input = File(folder, "source.mp4")
            val generated = FFmpegKit.executeWithArguments(arrayOf(
                "-hide_banner", "-y",
                "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=24:duration=1.2",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=1.2",
                "-shortest", "-c:v", "libx264", "-preset", "ultrafast",
                "-pix_fmt", "yuv420p", "-c:a", "aac", input.absolutePath
            ))
            assertTrue("Synthetic video generation failed: ${generated.output}", ReturnCode.isSuccess(generated.returnCode))
            verifyEditorCompatibleMp4(input, requireAudio = true)
            val edited = File(folder, "edited.mp4")
            val settings = EditSettings(
                startSeconds = 0.0,
                endSeconds = 0.95,
                rotation = 0,
                flipHorizontal = false,
                flipVertical = false,
                mute = false,
                brightness = 0.02,
                contrast = 1.05,
                saturation = 1.1,
                sharpen = 0.1,
                cropAspect = "Original",
                patchRegion = false,
                regionX = 0.0,
                regionY = 0.0,
                regionWidth = 0.1,
                regionHeight = 0.1,
                outputHeight = 240,
                overlayText = "StreamNest test",
                stabilize = true,
                interpolateFrames = true,
                videoFadeInSeconds = 0.1,
                videoFadeOutSeconds = 0.1
            )
            runBlocking { editVideo(input, edited, settings) {} }
            verifyEditorCompatibleMp4(edited, requireAudio = true)
            assertTrue("Edited MP4 must be nonempty", edited.length() > 4096L)
        } finally {
            folder.deleteRecursively()
        }
    }
}
