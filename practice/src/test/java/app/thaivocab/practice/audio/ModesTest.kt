package app.thaivocab.practice.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModesTest {
    private val rate = 16_000

    /** [silence] seconds of silence, then each value for half a second. */
    private fun clip(silence: Double, vararg values: Float): Clip {
        val lead = (silence * rate).toInt()
        return Clip(FloatArray(lead + values.size * rate / 2) { i -> if (i < lead) 0f else values[(i - lead) / (rate / 2)] })
    }

    @Test fun `the buttons have the labels of the design`() {
        assertEquals(listOf("Thai", "Me", "Thai, then me", "Word by word", "Overlay"), Mode.entries.map { it.label })
    }

    @Test fun `a Clip keeps the full samples and a copy without the leading silence`() {
        val c = clip(0.5, 0.3f)
        assertEquals(rate, c.full.size)
        assertEquals(rate / 2 + 320, c.trimmed.size)
    }

    @Test fun `Thai and Me play one trimmed clip at normal speed`() {
        val thai = clip(0.5, 0.3f); val me = clip(1.0, 0.6f)
        val t = parts(Mode.THAI, thai, me)
        assertEquals(1, t.size); assertTrue(t[0].first === thai.trimmed); assertEquals(1f, t[0].second)
        val m = parts(Mode.ME, thai, me)
        assertEquals(1, m.size); assertTrue(m[0].first === me.trimmed); assertEquals(1f, m[0].second)
    }

    @Test fun `Thai, then me is both trimmed clips with 300 ms of silence between them`() {
        val thai = clip(0.5, 0.3f); val me = clip(1.0, 0.6f)
        val p = parts(Mode.THAI_THEN_ME, thai, me).single().first
        assertEquals(thai.trimmed.size + 4800 + me.trimmed.size, p.size)
        assertEquals(0.3f, p[thai.trimmed.size - 1])
        assertEquals(0f, p[thai.trimmed.size + 100])
        assertEquals(0.6f, p[p.size - 1])
    }

    @Test fun `Overlay mixes the trimmed clips, so both voices start together`() {
        val thai = clip(0.5, 0.4f); val me = clip(1.0, 0.6f)
        val p = parts(Mode.OVERLAY, thai, me).single().first
        assertEquals(rate / 2 + 320, p.size)
        assertEquals(0f, p[0])                // the 20 ms that trimStart keeps
        assertEquals(0.5f, p[320], 1e-6f)     // (0.4 + 0.6) / 2: both first loud samples at the same index
    }

    @Test fun `Word by word cuts the untrimmed clips, because the server times count from the start of the file`() {
        // Model: 0.5 s silence, word A (0.3) 0.5-1.0, word B (0.6) 1.0-1.5.
        // Attempt: 1.0 s silence, word A (0.2) 1.0-1.5, word B (0.8) 1.5-2.0.
        val thai = clip(0.5, 0.3f, 0.6f); val me = clip(1.0, 0.2f, 0.8f)
        val p = parts(Mode.WORD_BY_WORD, thai, me, listOf(0.5 to 1.0, 1.0 to 1.5), listOf(1.0 to 1.5, 1.5 to 2.0))
        assertEquals(4, p.size)
        val expected = listOf(0.3f, 0.2f, 0.6f, 0.8f)   // model A, user A, model B, user B
        for ((i, part) in p.withIndex()) {
            assertEquals(rate / 2, part.first.size)
            assertTrue("part $i", part.first.all { it == expected[i] })
            assertEquals(1f, part.second, 1e-6f)
        }
    }

    @Test fun `Word by word plays both slices of a word at the same length`() {
        // Model word 0.5 s, user word 1.0 s: target 0.75 s. Speeds 0.5/0.75 and 1.0/0.75.
        val thai = Clip(FloatArray(rate) { 0.5f }); val me = Clip(FloatArray(rate * 2) { 0.5f })
        val p = parts(Mode.WORD_BY_WORD, thai, me, listOf(0.0 to 0.5), listOf(0.0 to 1.0))
        assertEquals(2f / 3f, p[0].second, 1e-6f)
        assertEquals(4f / 3f, p[1].second, 1e-6f)
        // Played length = samples / rate / speed: the same for both.
        assertEquals(p[0].first.size / p[0].second, p[1].first.size / p[1].second, 1f)
    }

    @Test fun `the speed stays between 0,5 and 2`() {
        // Model word 0.1 s, user word 1.9 s: target 1.0 s. Unclamped speeds would be 0.1 and 1.9.
        val thai = Clip(FloatArray(rate * 2) { 0.5f }); val me = Clip(FloatArray(rate * 2) { 0.5f })
        val p = parts(Mode.WORD_BY_WORD, thai, me, listOf(0.0 to 0.1), listOf(0.0 to 1.9))
        assertEquals(0.5f, p[0].second, 1e-6f)
        assertEquals(1.9f, p[1].second, 1e-6f)
        assertEquals(2f, speedFor(FloatArray(rate * 3), WordPair(FloatArray(0), FloatArray(0), 1.0)), 1e-6f)
        assertEquals(1f, speedFor(FloatArray(0), WordPair(FloatArray(0), FloatArray(0), 0.0)), 1e-6f)
    }

    @Test fun `Word by word without times gives no parts`() {
        val c = clip(0.0, 0.3f)
        assertTrue(parts(Mode.WORD_BY_WORD, c, c, null, listOf(0.0 to 0.5)).isEmpty())
        assertTrue(parts(Mode.WORD_BY_WORD, c, c, listOf(0.0 to 0.5), null).isEmpty())
    }

    @Test fun `Word by word is offered for more than one word with times for every word in both clips`() {
        val two = listOf(0.0 to 0.5, 0.5 to 1.0)
        assertTrue(wordByWordAvailable(2, two, two))
        assertFalse(wordByWordAvailable(1, two.take(1), two.take(1)))
        assertFalse(wordByWordAvailable(2, null, two))
        assertFalse(wordByWordAvailable(2, two, null))
        assertFalse(wordByWordAvailable(2, two, two.take(1)))
    }

    @Test fun `overlay with word times starts both clips at the first word and matches the speed`() {
        // Model: a sigh at 0.1 s, words from 1.0 s to 2.0 s. User: words from 0.5 s to 2.0 s.
        val thai = Clip(FloatArray(3 * RATE).also { it[RATE / 10] = 0.5f; it[RATE] = 0.9f })
        val me = Clip(FloatArray(3 * RATE).also { it[RATE / 2] = 0.8f })
        val plan = overlay(thai, me, listOf(1.0 to 1.4, 1.4 to 2.0), listOf(0.5 to 1.2, 1.2 to 2.0))
        val lead = (OVERLAY_LEAD * RATE).toInt()
        assertEquals(0.9f, plan.thai[lead], 0f)   // the first word, not the sigh
        assertEquals(0.8f, plan.me[lead], 0f)
        assertEquals(((1.0 + OVERLAY_LEAD + OVERLAY_TAIL) * RATE).toInt(), plan.thai.size)
        assertEquals(1.5f, plan.meSpeed, 0.001f)  // 1.5 s of speech in the time of 1.0 s
    }

    @Test fun `overlay limits the speed and works without word times`() {
        val thai = Clip(FloatArray(RATE).also { it[RATE / 2] = 0.9f })
        val me = Clip(FloatArray(RATE).also { it[RATE / 4] = 0.8f })
        assertEquals(1.6f, overlay(thai, me, listOf(0.0 to 0.2), listOf(0.0 to 0.9)).meSpeed, 0f)
        assertEquals(0.6f, overlay(thai, me, listOf(0.0 to 0.9), listOf(0.0 to 0.2)).meSpeed, 0f)
        val plain = overlay(thai, me, null, listOf(0.0 to 0.5))
        assertEquals(1f, plain.meSpeed, 0f)
        assertEquals(thai.trimmed.size, plain.thai.size)
        assertEquals(me.trimmed.size, plain.me.size)
    }

    // --- Speed of the Thai recording ---

    @Test fun `the speed button goes through all speeds and starts again`() {
        assertEquals(listOf(75, 50, 100), listOf(100, 75, 50).map(::nextThaiSpeed))
        assertEquals(100, nextThaiSpeed(33))
    }

    @Test fun `a slow speed changes the Thai clip and keeps the recording of the user at normal speed`() {
        val thai = clip(0.5, 0.3f); val me = clip(1.0, 0.6f)
        assertEquals(0.5f, parts(Mode.THAI, thai, me, speed = 0.5f).single().second)
        assertEquals(1f, parts(Mode.ME, thai, me, speed = 0.5f).single().second)
        val then = parts(Mode.THAI_THEN_ME, thai, me, speed = 0.5f)
        assertEquals(listOf(0.5f, 1f), then.map { it.second })
        assertTrue(then[0].first === thai.trimmed && then[1].first === me.trimmed)
    }

    @Test fun `Word by word at a slow speed keeps the same length for both slices`() {
        val thai = Clip(FloatArray(rate) { 0.5f }); val me = Clip(FloatArray(rate * 2) { 0.5f })
        val p = parts(Mode.WORD_BY_WORD, thai, me, listOf(0.0 to 0.5), listOf(0.0 to 1.0), 0.5f)
        assertEquals(1f / 3f, p[0].second, 1e-6f)
        assertEquals(p[0].first.size / p[0].second, p[1].first.size / p[1].second, 1f)
    }

    @Test fun `Overlay at half speed plays a user who speaks at half speed unchanged`() {
        // Model 1 s, user 2 s. The user's speed is 2 * 0.5 = 1. At the normal Thai speed the limit is 1.6.
        val clip = Clip(FloatArray(3 * RATE) { 0.5f })
        val thaiTimes = listOf(0.5 to 1.5); val meTimes = listOf(0.5 to 2.5)
        assertEquals(1f, overlay(clip, clip, thaiTimes, meTimes, 0.5f).meSpeed * 0.5f, 0.001f)
        assertEquals(1.6f, overlay(clip, clip, thaiTimes, meTimes).meSpeed, 0f)
    }
}
