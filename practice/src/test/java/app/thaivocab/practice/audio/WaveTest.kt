package app.thaivocab.practice.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveTest {
    private val rate = 16_000

    /** [silence] seconds of silence, then each value for half a second. */
    private fun clip(silence: Double, vararg values: Float): Clip {
        val lead = (silence * rate).toInt()
        return Clip(FloatArray(lead + values.size * rate / 2) { i -> if (i < lead) 0f else values[(i - lead) / (rate / 2)] })
    }

    // The Thai clip: 2 s, plays from 0.5 s, drawn from 0.75 s to 1.75 s.
    // The clip of the user: 3 s, plays from 0.5 s, drawn from 0.5 s to 2.5 s at speed 2. The axis has 1 s.
    private val axis = WaveAxis(ClipSpan(32_000, 24_000, 12_000, 16_000), ClipSpan(48_000, 40_000, 8_000, 32_000), 2f)

    private fun assertSegments(expected: List<Segment>, actual: List<Segment>) {
        assertEquals(expected.map { it.copy(from = 0f, to = 0f) }, actual.map { it.copy(from = 0f, to = 0f) })
        expected.zip(actual).forEach { (e, a) ->
            assertEquals(e.from, a.from, 1e-4f)
            assertEquals(e.to, a.to, 1e-4f)
        }
    }

    @Test fun `peaks gives the largest absolute sample of each bucket`() {
        assertArrayEquals(floatArrayOf(0.5f, 0.9f), peaks(floatArrayOf(0.1f, -0.5f, 0.2f, 0f, -0.9f, 0.3f), 2), 0f)
        assertArrayEquals(floatArrayOf(0.2f, 1f, 0.4f), peaks(floatArrayOf(0.2f, -3f, 0.4f), 3), 0f)
    }

    @Test fun `peaks of an empty clip are zeros and a short clip fills all buckets`() {
        assertArrayEquals(FloatArray(4), peaks(FloatArray(0), 4), 0f)
        assertArrayEquals(floatArrayOf(0.5f, 0.5f, 0.7f, 0.7f), peaks(floatArrayOf(0.5f, 0.7f), 4), 0f)
        assertEquals(0, peaks(floatArrayOf(0.5f), 0).size)
    }

    @Test fun `the drawing before a recording is the Thai clip without leading silence`() {
        val thai = clip(0.5, 0.3f, 0.6f)
        val d = waveDrawing(thai, null, buckets = 10)
        assertNull(d.me)
        assertNull(d.axis.me)
        assertEquals(ClipSpan(thai.full.size, thai.trimmed.size, thai.full.size - thai.trimmed.size, thai.trimmed.size), d.axis.thai)
        assertEquals(10, d.thai.size)
        assertEquals(0.6f, d.thai.last(), 0f)
        assertEquals(1.02, d.axis.seconds, 1e-9)
    }

    @Test fun `the drawing with a recording has the clips and the speed of overlay`() {
        val thai = clip(1.0, 0.3f, 0.3f)          // words from 1.0 s to 2.0 s
        val me = clip(0.5, 0.6f, 0.6f, 0.6f, 0.6f) // words from 0.5 s to 2.0 s
        val thaiTimes = listOf(1.0 to 1.5, 1.5 to 2.0)
        val meTimes = listOf(0.5 to 1.25, 1.25 to 2.0)
        val plan = overlay(thai, me, thaiTimes, meTimes)
        val d = waveDrawing(thai, me, thaiTimes, meTimes, buckets = 100)
        assertEquals(1.5f, d.axis.meSpeed, 0f)
        assertEquals(ClipSpan(thai.full.size, thai.trimmed.size, plan.thaiFrom, plan.thai.size), d.axis.thai)
        assertEquals(ClipSpan(me.full.size, me.trimmed.size, plan.meFrom, plan.me.size), d.axis.me)
        assertEquals((0.95 * rate).toInt(), plan.thaiFrom)
        assertEquals((0.45 * rate).toInt(), plan.meFrom)
        // Thai: 0.05 s + 1 s (the clip ends at the last word). Me: (0.05 s + 1.5 s + 0.15 s) / 1.5 = 1.133 s.
        assertEquals(1.7 / 1.5, d.axis.seconds, 1e-3)
        assertEquals(100, d.me!!.size)
        assertEquals(93, d.thai.size)
    }

    @Test fun `the drawing without word times has both trimmed clips at speed 1`() {
        val thai = clip(1.0, 0.3f)
        val me = clip(0.5, 0.6f, 0.6f)
        val d = waveDrawing(thai, me, null, listOf(0.5 to 1.5), buckets = 100)
        assertEquals(1f, d.axis.meSpeed, 0f)
        assertEquals(thai.trimmed.size, d.axis.thai.size)
        assertEquals(me.trimmed.size, d.axis.me!!.size)
        assertEquals(100, d.me!!.size)
        assertEquals(51, d.thai.size)
    }

    @Test fun `Thai waits at the ends of the drawing while the sound outside of it plays`() {
        assertSegments(
            listOf(
                Segment(Track.THAI, 0f, 0f, 0, 250),
                Segment(Track.THAI, 0f, 1f, 250, 1000),
                Segment(Track.THAI, 1f, 1f, 1250, 250),
            ),
            timeline(Mode.THAI, axis),
        )
    }

    @Test fun `Me moves through the wave of the user at normal speed`() {
        assertSegments(
            listOf(Segment(Track.ME, 0f, 1f, 0, 2000), Segment(Track.ME, 1f, 1f, 2000, 500)),
            timeline(Mode.ME, axis),
        )
    }

    @Test fun `Thai then me moves through the Thai wave and after the gap through the wave of the user`() {
        assertSegments(
            listOf(
                Segment(Track.THAI, 0f, 0f, 0, 250),
                Segment(Track.THAI, 0f, 1f, 250, 1000),
                Segment(Track.THAI, 1f, 1f, 1250, 250),
                Segment(Track.ME, 0f, 1f, 1800, 2000),
                Segment(Track.ME, 1f, 1f, 3800, 500),
            ),
            timeline(Mode.THAI_THEN_ME, axis),
        )
    }

    @Test fun `Overlay moves one time through the full axis`() {
        assertSegments(listOf(Segment(Track.BOTH, 0f, 1f, 0, 1000)), timeline(Mode.OVERLAY, axis))
    }

    @Test fun `Word by word moves through each word in both waves with the gap of the player`() {
        val thaiTimes = listOf(0.75 to 1.0, 1.0 to 1.5)
        val meTimes = listOf(0.5 to 1.0, 1.0 to 2.0)
        assertSegments(
            listOf(
                Segment(Track.THAI, 0f, 0.25f, 0, 375, part = 0),
                Segment(Track.ME, 0f, 0.25f, 625, 375, part = 1),
                Segment(Track.THAI, 0.25f, 0.75f, 1250, 750, part = 2),
                Segment(Track.ME, 0.25f, 0.75f, 2250, 750, part = 3),
            ),
            timeline(Mode.WORD_BY_WORD, axis, thaiTimes, meTimes),
        )
        assertTrue(timeline(Mode.WORD_BY_WORD, axis, thaiTimes, null).isEmpty())
    }

    @Test fun `the timeline has the times of the parts that the player gets`() {
        val thai = clip(1.0, 0.3f, 0.3f)
        val me = clip(0.5, 0.6f, 0.6f, 0.6f, 0.6f)
        val thaiTimes = listOf(1.0 to 1.5, 1.5 to 2.0)
        val meTimes = listOf(0.5 to 1.25, 1.25 to 2.0)
        val d = waveDrawing(thai, me, thaiTimes, meTimes)
        val played = parts(Mode.WORD_BY_WORD, thai, me, thaiTimes, meTimes)
        val segments = timeline(Mode.WORD_BY_WORD, d.axis, thaiTimes, meTimes)
        assertEquals(played.size, segments.size)
        var at = 0L
        played.zip(segments).forEach { (part, s) ->
            val ms = Math.round(part.first.size * 1000.0 / rate / part.second)
            assertEquals(at, s.startMs)
            assertEquals(ms, s.durationMs)
            at += ms + 250
        }
        // "Thai, then me": the recording of the user starts after the trimmed Thai clip and 0.3 s.
        val then = timeline(Mode.THAI_THEN_ME, d.axis)
        assertEquals(thai.trimmed.size * 1000L / rate + 300, then.first { it.track == Track.ME }.startMs)
        assertEquals(
            parts(Mode.THAI_THEN_ME, thai, me)[0].first.size * 1000L / rate,
            then.last().let { it.startMs + it.durationMs },
        )
    }

    @Test fun `no movement without a recording for the modes that need one`() {
        val alone = WaveAxis(ClipSpan(32_000, 24_000, 8_000, 24_000), null)
        assertSegments(listOf(Segment(Track.THAI, 0f, 1f, 0, 1500)), timeline(Mode.THAI, alone))
        assertTrue(timeline(Mode.ME, alone).isEmpty())
        assertTrue(timeline(Mode.THAI_THEN_ME, alone).isEmpty())
        assertTrue(timeline(Mode.WORD_BY_WORD, alone, listOf(0.0 to 1.0), listOf(0.0 to 1.0)).isEmpty())
    }

    @Test fun `playheadAt gives the place in the segment of the moment and nothing in a silence`() {
        val segments = listOf(Segment(Track.THAI, 0.2f, 0.6f, 100, 400), Segment(Track.ME, 0.5f, 0.5f, 800, 200))
        assertNull(playheadAt(segments, 99))
        assertEquals(PlayheadAt(Track.THAI, 0.2f), playheadAt(segments, 100))
        assertEquals(0.4f, playheadAt(segments, 300)!!.fraction, 1e-6f)
        assertNull(playheadAt(segments, 500))
        assertEquals(PlayheadAt(Track.ME, 0.5f), playheadAt(segments, 900))
        assertNull(playheadAt(segments, 1000))
        assertNull(playheadAt(emptyList(), 0))
    }

    @Test fun `at a slow Thai speed the playhead has the times of the parts that the player gets`() {
        val thai = clip(1.0, 0.3f, 0.3f)
        val me = clip(0.5, 0.6f, 0.6f, 0.6f, 0.6f)
        val thaiTimes = listOf(1.0 to 1.5, 1.5 to 2.0)
        val meTimes = listOf(0.5 to 1.25, 1.25 to 2.0)
        val axis = waveDrawing(thai, me, thaiTimes, meTimes, speed = 0.5f).axis
        for (mode in listOf(Mode.THAI, Mode.THAI_THEN_ME, Mode.WORD_BY_WORD)) {
            val played = parts(mode, thai, me, thaiTimes, meTimes, 0.5f)
            val segments = timeline(mode, axis, thaiTimes, meTimes, speed = 0.5f)
            var at = 0L
            played.forEachIndexed { i, (clip, speed) ->
                val ms = clip.size * 1000.0 / rate / speed
                val own = segments.filter { it.part == i }
                assertEquals("$mode $i", at.toDouble(), own.first().startMs.toDouble(), 3.0)
                assertEquals("$mode $i", ms, own.sumOf { it.durationMs }.toDouble(), 3.0)
                at += Math.round(ms) + 250
            }
        }
        assertEquals(axis.seconds * 2000, timeline(Mode.OVERLAY, axis, speed = 0.5f).single().durationMs.toDouble(), 1.0)
    }
}
