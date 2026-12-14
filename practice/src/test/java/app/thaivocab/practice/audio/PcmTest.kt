package app.thaivocab.practice.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmTest {
    private val rate = 16_000

    @Test fun `trimStart removes the silence before the first loud sample, minus 20 ms`() {
        val clip = FloatArray(rate) { if (it >= 8000) 0.5f else 0f }   // loud from 0.5 s
        assertEquals(rate - 8000 + 320, trimStart(clip, rate).size)
    }

    @Test fun `trimStart keeps a clip that is silent everywhere`() {
        assertEquals(100, trimStart(FloatArray(100), rate).size)
    }

    @Test fun `mix adds two clips at half volume and keeps the longer length`() {
        assertArrayEquals(floatArrayOf(0.5f, 0.5f, 0.25f), mix(floatArrayOf(0.5f, 0.5f, 0.5f), floatArrayOf(0.5f, 0.5f)), 1e-6f)
    }

    @Test fun `slice cuts by seconds and stays inside the clip`() {
        val clip = FloatArray(rate * 2) { it.toFloat() }
        assertEquals(rate / 2, slice(clip, rate, 0.5, 1.0).size)
        assertEquals(8000f, slice(clip, rate, 0.5, 1.0)[0])
        assertEquals(rate, slice(clip, rate, 1.0, 9.0).size)
    }

    @Test fun `resample halves the length from 32 kHz to 16 kHz`() {
        assertEquals(1600, resample(FloatArray(3200), 32_000, rate).size)
    }

    /** A sine of [hz] at the rate [from], resampled to 16 kHz: the mean square, without the two ends. */
    private fun powerAfterResample(hz: Double, from: Int): Double {
        val clip = FloatArray(from) { i -> kotlin.math.sin(2 * Math.PI * hz * i / from).toFloat() }   // 1 second
        val out = resample(clip, from, rate)
        assertEquals(rate, out.size)
        val middle = out.copyOfRange(rate / 10, rate - rate / 10)
        return middle.sumOf { (it * it).toDouble() } / middle.size
    }

    @Test fun `resample to a lower rate keeps most of a 7 kHz sine`() {
        // The mean square of a full sine is 0.5.
        assertTrue(powerAfterResample(7_000.0, 44_100) > 0.5 * 0.7)
    }

    @Test fun `resample to a lower rate removes most of a 12 kHz sine`() {
        // 12 kHz is above half of 16 kHz. Without a low-pass, it comes back as a 4 kHz sine with the full power.
        assertTrue(powerAfterResample(12_000.0, 44_100) < 0.5 * 0.05)
    }

    @Test fun `resample to a lower rate keeps a constant signal, also at the ends`() {
        val out = resample(FloatArray(4410) { 0.5f }, 44_100, rate)
        assertEquals(1600, out.size)
        out.forEach { assertEquals(0.5f, it, 1e-4f) }
    }

    @Test fun `resample to a higher rate interpolates between two samples`() {
        assertArrayEquals(floatArrayOf(0f, 0.5f, 1f, 1f), resample(floatArrayOf(0f, 1f), 8_000, rate), 1e-6f)
    }

    @Test fun `toPcm16 gives 16-bit numbers and limits values outside the range`() {
        assertArrayEquals(shortArrayOf(0, 16383, 32767, -32767, 32767), toPcm16(floatArrayOf(0f, 0.5f, 1f, -1f, 2f)))
    }

    @Test fun `concat joins clips with a gap of silence`() {
        assertEquals(100 + 4800 + 50, concat(listOf(FloatArray(100), FloatArray(50)), rate, gapSeconds = 0.3).size)
    }

    @Test fun `wordPairs gives the model slice and the user slice for each word`() {
        val model = FloatArray(rate); val user = FloatArray(rate * 2)
        val pairs = wordPairs(model, listOf(0.0 to 0.5, 0.5 to 1.0), user, listOf(0.0 to 1.0, 1.0 to 2.0), rate)
        assertEquals(2, pairs.size)
        assertEquals(rate / 2, pairs[0].model.size)
        assertEquals(rate, pairs[0].user.size)
        assertEquals(0.75, pairs[0].targetSeconds, 1e-9)   // mean of 0.5 s and 1.0 s
    }
}
