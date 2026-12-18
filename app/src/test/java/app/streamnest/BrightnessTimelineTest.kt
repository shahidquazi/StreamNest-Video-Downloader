package app.streamnest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrightnessTimelineTest {
    @Test fun interpolatesMultipleKeysAtArbitraryPositions() {
        val keys = listOf(
            TimelineKeyframe(0.0, -0.2),
            TimelineKeyframe(2.0, 0.2),
            TimelineKeyframe(5.0, 0.0),
            TimelineKeyframe(10.0, 0.3)
        )
        assertEquals(0.0, BrightnessTimeline.interpolate(keys, 1.0, 0.0), 1e-6)
        assertEquals(0.1, BrightnessTimeline.interpolate(keys, 3.5, 0.0), 1e-6)
        assertEquals(0.15, BrightnessTimeline.interpolate(keys, 7.5, 0.0), 1e-6)
    }

    @Test fun exportsOnlyTrimmedTimelineWithRamps() {
        val keys = listOf(TimelineKeyframe(0.0, -0.2),
            TimelineKeyframe(2.0, 0.2), TimelineKeyframe(5.0, 0.0))
        val filter = BrightnessTimeline.ffmpegExpression(keys, 1.0, 4.0, 0.0)
        assertTrue(filter.startsWith("0.000000"))
        assertTrue(filter.contains("min(1\\,max(0\\,"))
        assertTrue(filter.contains("1.000000"))
    }

    @Test fun positionKeyframesClampToOverlayBoundsAndPlaybackSpeed() {
        val keys = listOf(TimelineKeyframe(0.0, 0.1), TimelineKeyframe(4.0, 0.8))
        val filter = BrightnessTimeline.ffmpegExpression(
            keys, 0.0, 4.0, 0.1, minimum = 0.0, maximum = 0.9, timeScale = 0.5)
        assertTrue(filter.contains("0.700000"))
        assertTrue(filter.contains("2.000000"))
        assertEquals(0.45, BrightnessTimeline.interpolate(keys, 2.0, 0.1), 1e-6)
    }

    @Test fun emptyKeyframesUseFallback() {
        assertEquals("0.150000", BrightnessTimeline.ffmpegExpression(
            emptyList(), 0.0, 4.0, 0.15))
    }
}
