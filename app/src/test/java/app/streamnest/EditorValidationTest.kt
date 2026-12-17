package app.streamnest

import org.junit.Assert.assertEquals
import org.junit.Test

class EditorValidationTest {
    @Test fun trimStartAndEndMustBeFiniteAndOrdered() {
        EditorValidation.validateTrim(0.0, 5.0, 10.0)
        fails { EditorValidation.validateTrim(-1.0, 2.0) }
        fails { EditorValidation.validateTrim(Double.NaN, null) }
        fails { EditorValidation.validateTrim(3.0, 3.0) }
        fails { EditorValidation.validateTrim(6.0, 7.0, 5.0) }
        fails { EditorValidation.validateTrim(0.0, 11.0, 10.0) }
    }

    @Test fun splitsRequireNonemptyTwoClips() {
        EditorValidation.validateSplit(2.0, 5.0)
        fails { EditorValidation.validateSplit(0.0, 5.0) }
        fails { EditorValidation.validateSplit(4.99, 5.0) }
        fails { EditorValidation.validateSplit(Double.POSITIVE_INFINITY, 5.0) }
    }

    @Test fun clipDurationRespectsPlaybackSpeed() {
        assertEquals(3.0, EditorValidation.durationAfterSpeed(2.0, 8.0, 2.0), 0.000001)
        assertEquals(12.0, EditorValidation.durationAfterSpeed(2.0, 8.0, 0.5), 0.000001)
        fails { EditorValidation.durationAfterSpeed(2.0, 8.0, 0.0) }
    }

    @Test fun interpolationForces60fpsOtherwiseClamps() {
        assertEquals(60, EditorValidation.outputFrameRate(24, true))
        assertEquals(24, EditorValidation.outputFrameRate(12, false))
        assertEquals(60, EditorValidation.outputFrameRate(120, false))
        assertEquals(30, EditorValidation.outputFrameRate(30, false))
    }

    @Test fun letterboxedPortraitVideoUsesActualVisibleRegion() {
        val v = EditorValidation.videoViewport(360f, 190f, 1080, 1920)
        assertEquals(106.875f, v.width, 0.01f)
        assertEquals(190f, v.height, 0.01f)
        assertEquals(126.5625f, v.left, 0.01f)
        assertEquals(0f, v.top, 0.01f)
    }

    @Test fun landscapeVideoUsesCenteredLetterboxing() {
        val v = EditorValidation.videoViewport(360f, 190f, 1920, 1080)
        assertEquals(337.78f, v.width, 0.1f)
        assertEquals(190f, v.height, 0.01f)
        assertEquals(11.11f, v.left, 0.1f)
    }

    private fun fails(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected validation failure.
        }
    }
}
