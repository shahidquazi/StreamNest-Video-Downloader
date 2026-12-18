package app.streamnest

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Must be run on an Android emulator/device; does NOT run as a pure JVM test. */
@RunWith(AndroidJUnit4::class)
class TimelineResponsiveScreenshotTest {
    @get:Rule val rule = createComposeRule()

    @Test fun viewport320dp() = assertTimelineAtWidth(320)
    @Test fun viewport360dp() = assertTimelineAtWidth(360)
    @Test fun viewport411dp() = assertTimelineAtWidth(411)

    private fun assertTimelineAtWidth(widthDp: Int) {
        lateinit var screenshotFolder: File
        rule.setContent {
            val context = LocalContext.current
            screenshotFolder = File(context.getExternalFilesDir(null), "qa-screenshots")
            var timeline by remember { mutableStateOf(TimelineSequence.default(8.0)) }
            Box(Modifier.width(widthDp.dp)) {
                MultiTrackTimeline(timeline, brightness = 0f, audioVolume = 1f, onTimelineChange = { timeline = it })
            }
        }
        rule.onNodeWithText("Multitrack timeline").assertIsDisplayed()
        rule.onNodeWithText("VIDEO").assertIsDisplayed()
        rule.onNodeWithText("TEXT").assertIsDisplayed()
        rule.onNodeWithText("AUDIO").assertIsDisplayed()
        rule.onNodeWithText("EFFECT").assertIsDisplayed()
        rule.onNodeWithText("+ Keyframe").assertIsDisplayed()
        rule.waitForIdle()
        val screenshot = rule.onRoot().captureToImage().asAndroidBitmap()
        assertTrue(screenshot.width > 0 && screenshot.height > 0)
        screenshotFolder.mkdirs()
        File(screenshotFolder, "timeline-${widthDp}dp.png").outputStream().use {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
