package app.thaivocab.practice.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Sample rate of every clip after [decode]. */
const val RATE = 16_000

/**
 * Reads an audio file as mono samples at 16 kHz in the range -1..1.
 * A 16-bit PCM WAV file is read directly. Every other file (MP3, M4A, a WAV file in another
 * sample format) goes through the Android decoders.
 */
fun decode(file: File): FloatArray {
    val head = ByteArray(4)
    val read = file.inputStream().use { it.read(head) }
    if (read == 4 && isWav(head)) {
        try {
            return wavToMono16k(file.readBytes())
        } catch (_: IOException) {
            // Not 16-bit PCM, or a damaged header: the Android decoder gets the file.
        }
    }
    return decodeWithCodec(file)
}

fun isWav(bytes: ByteArray): Boolean =
    bytes.size >= 4 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()

/**
 * The samples of a 16-bit PCM WAV file, as mono at 16 kHz. Walks the chunks to find "fmt "
 * and "data", so extra chunks (for example "LIST") can be at any position.
 * Throws IOException for a file that is not a 16-bit PCM WAV file.
 */
fun wavToMono16k(bytes: ByteArray): FloatArray {
    if (bytes.size < 12 || !isWav(bytes) || String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") {
        throw IOException("Not a WAV file")
    }
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    var channels = 0
    var rate = 0
    var pos = 12
    while (pos + 8 <= bytes.size) {
        val id = String(bytes, pos, 4, Charsets.US_ASCII)
        // The size is an unsigned 32-bit number. A recorder that does not go back to write
        // the sizes leaves 0 or 0xFFFFFFFF, so the size is limited to the bytes that exist.
        val declared = buf.getInt(pos + 4).toLong() and 0xFFFFFFFFL
        val start = pos + 8
        val size = minOf(declared, (bytes.size - start).toLong()).toInt()
        when (id) {
            "fmt " -> {
                if (size < 16) throw IOException("WAV: short fmt chunk")
                val format = buf.getShort(start).toInt() and 0xFFFF
                channels = buf.getShort(start + 2).toInt() and 0xFFFF
                rate = buf.getInt(start + 4)
                val bits = buf.getShort(start + 14).toInt() and 0xFFFF
                // 1 = PCM. 0xFFFE = "extensible" header; with 16 bits the data is PCM too.
                if ((format != 1 && format != 0xFFFE) || bits != 16) throw IOException("WAV: not 16-bit PCM")
                if (channels < 1 || rate < 1) throw IOException("WAV: bad channel count or sample rate")
            }
            "data" -> {
                if (channels == 0) throw IOException("WAV: data chunk before fmt chunk")
                // A streamed file can have the data size 0: then the data runs to the end of the file.
                val length = if (declared == 0L) bytes.size - start else size
                val samples = FloatArray(length / 2) { i -> buf.getShort(start + i * 2) / 32768f }
                return toMono16k(samples, channels, rate)
            }
        }
        pos = start + size + (size and 1) // chunks are padded to an even length
    }
    throw IOException("WAV: no data chunk")
}

/** [interleaved]: the samples of all channels, frame after frame. Returns mono at 16 kHz. */
fun toMono16k(interleaved: FloatArray, channels: Int, rate: Int): FloatArray {
    val mono = if (channels == 1) interleaved else FloatArray(interleaved.size / channels) { f ->
        var sum = 0f
        for (c in 0 until channels) sum += interleaved[f * channels + c]
        sum / channels
    }
    return resample(mono, rate, RATE)
}

/** Decodes the first audio track of [file] with MediaExtractor and MediaCodec. */
private fun decodeWithCodec(file: File): FloatArray {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(file.path)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw IOException("No audio track in ${file.name}")
        extractor.selectTrack(track)
        val inFormat = extractor.getTrackFormat(track)
        codec = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(inFormat, null, null, 0)
        codec.start()

        // The output format is valid after the codec reports it; the input format is the first guess.
        var rate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var float = false
        var out = FloatArray(1 shl 16)
        var count = 0
        fun add(v: Float) {
            if (count == out.size) out = out.copyOf(out.size * 2)
            out[count++] = v
        }

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var idle = 0
        // Loop passes one after the other, before the end of the input, in which the codec took no input and gave no output.
        var stalled = 0
        while (!outputDone) {
            // Each pass without input and output waits 20 ms in the two dequeue calls: 500 passes are 10 seconds.
            if (!inputDone && ++stalled > 500) throw IOException("The decoder accepted no input and returned no sound for ${file.name}")
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    stalled = 0
                    val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                o >= 0 -> {
                    idle = 0
                    stalled = 0
                    if (info.size > 0) {
                        val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                        b.position(info.offset).limit(info.offset + info.size)
                        if (float) { val fb = b.asFloatBuffer(); while (fb.hasRemaining()) add(fb.get()) }
                        else { val sb = b.asShortBuffer(); while (sb.hasRemaining()) add(sb.get() / 32768f) }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
                // No output for 5 seconds after the last input: stop, so a broken file cannot block the caller.
                inputDone && ++idle > 500 -> throw IOException("The decoder returned no end for ${file.name}")
            }
        }
        return toMono16k(out.copyOf(count), channels, rate)
    } catch (e: IllegalStateException) { // MediaCodec errors
        throw IOException("Cannot decode ${file.name}: ${e.message}", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("Cannot decode ${file.name}: ${e.message}", e)
    } finally {
        runCatching { codec?.stop() }
        codec?.release()
        extractor.release()
    }
}
