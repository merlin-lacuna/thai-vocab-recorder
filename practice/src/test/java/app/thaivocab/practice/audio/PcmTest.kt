package app.thaivocab.practice.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
