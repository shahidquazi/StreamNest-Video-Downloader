package app.streamnest

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Android UI smoke tests. No downloader network calls or source-platform
 * authentication are required, but the activity and Compose navigation must launch.
 */
@RunWith(AndroidJUnit4::class)
class StreamNestUiSmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun mainNavigationOpensDownloadsAndSettings() {
        compose.onNodeWithText("Home").assertExists()
        compose.onNodeWithText("Downloads").performClick()
        compose.onNodeWithText("No downloads yet").assertExists()
        compose.onNodeWithText("Settings").performClick()
        compose.onNodeWithText("Auto-paste copied links").assertExists()
    }
}
