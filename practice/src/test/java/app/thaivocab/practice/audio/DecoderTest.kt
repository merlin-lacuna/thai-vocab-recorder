package app.thaivocab.practice.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DecoderTest {
    private fun chunk(id: String, body: ByteArray): ByteArray =
        id.toByteArray(Charsets.US_ASCII) +
            ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size).array() +
            body + (if (body.size % 2 == 1) byteArrayOf(0) else byteArrayOf())

    private fun fmt(rate: Int, channels: Int, bits: Int = 16, format: Int = 1): ByteArray =
        ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(format.toShort()).putShort(channels.toShort()).putInt(rate)
            .putInt(rate * channels * bits / 8).putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
            .array()

    private fun data(samples: ShortArray): ByteArray =
        ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { b -> samples.forEach { b.putShort(it) } }.array()

    /** A WAV file from its chunks, in the given order. */
    private fun wav(vararg chunks: ByteArray): ByteArray {
        val body = ByteArrayOutputStream().also { o -> o.write("WAVE".toByteArray()); chunks.forEach { o.write(it) } }.toByteArray()
        return "RIFF".toByteArray() + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size).array() + body
    }

    @Test fun `isWav checks the first four bytes`() {
        assertTrue(isWav(wav(chunk("fmt ", fmt(16_000, 1)), chunk("data", data(shortArrayOf(1))))))
        assertFalse(isWav(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0)))
        assertFalse(isWav(byteArrayOf()))
    }

    @Test fun `mono 16 kHz samples are scaled to the range -1 to 1`() {
        val bytes = wav(chunk("fmt ", fmt(16_000, 1)), chunk("data", data(shortArrayOf(0, 16384, -16384, -32768, 32767))))
        assertArrayEquals(floatArrayOf(0f, 0.5f, -0.5f, -1f, 32767 / 32768f), wavToMono16k(bytes), 1e-6f)
    }

    @Test fun `stereo 44100 Hz becomes mono 16 kHz`() {
        // One second: left 0.5, right -0.25 in every frame. The mean is 0.125.
        val frames = 44_100
        val samples = ShortArray(frames * 2) { if (it % 2 == 0) 16384 else -8192 }
        val out = wavToMono16k(wav(chunk("fmt ", fmt(44_100, 2)), chunk("data", data(samples))))
        assertEquals(16_000, out.size)
        assertTrue(out.all { kotlin.math.abs(it - 0.125f) < 1e-6f })
    }

    @Test fun `a LIST chunk before the data chunk is skipped`() {
        // The LIST body has an odd length, so one pad byte follows it.
        val bytes = wav(
            chunk("fmt ", fmt(16_000, 1)),
            chunk("LIST", "INFOISFT\u0005\u0000\u0000\u0000Lavf\u0000".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0)),
            chunk("data", data(shortArrayOf(16384, -16384))),
        )
        assertArrayEquals(floatArrayOf(0.5f, -0.5f), wavToMono16k(bytes), 1e-6f)
    }

    @Test fun `a data size larger than the file is cut to the bytes that exist`() {
        // A recorder that does not go back to write the sizes leaves 0xFFFFFFFF in the header.
        val good = wav(chunk("fmt ", fmt(16_000, 1)), chunk("data", data(shortArrayOf(16384, -16384, 8192))))
        val at = good.size - 6 - 4
        val broken = good.copyOf().also { for (i in 0 until 4) it[at + i] = 0xFF.toByte() }
        assertArrayEquals(floatArrayOf(0.5f, -0.5f, 0.25f), wavToMono16k(broken), 1e-6f)
    }

    @Test fun `a WAV file that is not 16-bit PCM is refused`() {
        val bytes = wav(chunk("fmt ", fmt(16_000, 1, bits = 8)), chunk("data", byteArrayOf(1, 2, 3, 4)))
        assertThrows(IOException::class.java) { wavToMono16k(bytes) }
    }

    @Test fun `a WAV file without a data chunk is refused`() {
        assertThrows(IOException::class.java) { wavToMono16k(wav(chunk("fmt ", fmt(16_000, 1)))) }
    }

    @Test fun `toMono16k takes the mean of the channels of each frame`() {
        assertArrayEquals(floatArrayOf(0.25f, 0f), toMono16k(floatArrayOf(0.5f, 0f, -0.5f, 0.5f), 2, 16_000), 1e-6f)
    }
}
