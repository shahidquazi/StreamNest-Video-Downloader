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

    private fun fails(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected validation failure.
        }
    }
}
