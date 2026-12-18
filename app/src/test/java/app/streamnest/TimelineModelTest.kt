package app.streamnest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineModelTest {
    @Test fun separateTracksCanOverlapInTime() {
        val timeline = TimelineSequence.default(12.0)
        assertEquals(1, timeline.clipsAt(5.0, TrackType.VIDEO).size)
        assertEquals(1, timeline.clipsAt(5.0, TrackType.AUDIO).size)
        assertEquals(1, timeline.clipsAt(5.0, TrackType.EFFECT).size)
        assertTrue(timeline.clipsAt(12.0, TrackType.VIDEO).isEmpty())
    }

    @Test fun keyframesInterpolateAndCanBeReplaced() {
        val original = TimelineClip("e1", TrackType.EFFECT, "brightness", 0.0, 8.0)
        val clip = original.setKeyframe(0.0, -0.2).setKeyframe(8.0, 0.2)
        assertEquals(0.0, clip.valueAt(4.0, 1.0), 0.000001)
        assertEquals(-0.2, clip.valueAt(-2.0, 1.0), 0.000001)
        assertEquals(0.2, clip.valueAt(10.0, 1.0), 0.000001)
        assertEquals(2, clip.setKeyframe(8.0, 0.1).keyframes.size)
        assertEquals(1, clip.removeKeyframe(8.0).keyframes.size)
    }

    @Test fun splitMaintainsDurationAndKeyframeBoundaries() {
        val before = TimelineSequence.default(10.0)
        val after = before.split("source-video", 4.0)
        assertEquals(4, after.clips.size)
        assertEquals(1, after.clipsAt(2.0, TrackType.VIDEO).size)
        assertEquals(1, after.clipsAt(6.0, TrackType.VIDEO).size)
        assertEquals(4.0, after.clips.single { it.id == "source-video" }.durationSeconds, 0.0001)
    }

    @Test fun moveAndTrimClipActuallyUpdateTimelineAndPreserveBounds() {
        val clip = TimelineClip("music-1", TrackType.AUDIO, "music.mp3", 1.0, 4.0)
            .setKeyframe(1.0, 0.3).setKeyframe(3.0, 0.8)
        val source = TimelineSequence.default(10.0).add(clip)
        val moved = source.move("music-1", 4.0)
        val movedTrack = moved.clips.single { it.id == "music-1" }
        assertEquals(4.0, movedTrack.inSeconds, 1e-6)
        assertEquals(6.0, movedTrack.keyframes[1].timeSeconds, 1e-6)
        val trimmed = moved.trim("music-1", 5.0, 7.0)
        val newTrack = trimmed.clips.single { it.id == "music-1" }
        assertEquals(2.0, newTrack.durationSeconds, 1e-6)
        assertEquals(1, newTrack.keyframes.size)
        assertFalse(runCatching { trimmed.move("music-1", 9.0) }.isSuccess)
        assertFalse(runCatching { trimmed.trim("music-1", -1.0, 2.0) }.isSuccess)
    }

    @Test fun cannotAddDuplicateOrOutOfBoundsClip() {
        val timeline = TimelineSequence.default(10.0)
        assertFalse(runCatching { timeline.add(timeline.clips.first()) }.isSuccess)
        assertFalse(runCatching { timeline.add(TimelineClip("extra", TrackType.TEXT, "t", 9.0, 3.0)) }.isSuccess)
        assertEquals(10.0, timeline.seek(100.0).playheadSeconds, 0.0001)
    }
}
