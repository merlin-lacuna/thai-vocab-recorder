package app.thaivocab.practice.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Pure functions on PCM clips: mono FloatArray, range -1..1. The practice screen uses 16 000 Hz.

/** Removes leading silence. Keeps 20 ms before the first sample above [threshold]. */
fun trimStart(clip: FloatArray, rate: Int, threshold: Float = 0.02f): FloatArray {
    val first = clip.indexOfFirst { abs(it) > threshold }
    if (first < 0) return clip
    return clip.copyOfRange(max(0, first - rate / 50), clip.size)
}

/** Both clips at the same moment, each at half volume. */
fun mix(a: FloatArray, b: FloatArray): FloatArray =
    FloatArray(max(a.size, b.size)) { i -> (a.getOrElse(i) { 0f } + b.getOrElse(i) { 0f }) / 2f }

/** The part of [clip] from [start] to [end] (seconds). Times outside the clip are moved to its limits. */
fun slice(clip: FloatArray, rate: Int, start: Double, end: Double): FloatArray {
    val (from, to) = sliceRange(clip.size, rate, start, end)
    return clip.copyOfRange(from, to)
}

/** The first sample and the sample after the last sample that [slice] takes from a clip of [size] samples. */
fun sliceRange(size: Int, rate: Int, start: Double, end: Double): Pair<Int, Int> {
    val from = min(size, max(0, (start * rate).toInt()))
    return from to min(size, max(from, (end * rate).toInt()))
}

/** The samples as 16-bit numbers. Values outside -1..1 are moved to the limits. */
fun toPcm16(clip: FloatArray): ShortArray =
    ShortArray(clip.size) { i -> (clip[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }

/** Number of zero points of the low-pass curve on each side of its centre, in [resample]. */
private const val LOW_PASS_ZEROS = 12

/**
 * Changes the sample rate from [from] to [to] Hz.
 * To a higher rate: linear interpolation; enough for speech playback.
 * To a lower rate: each output sample is a weighted mean of the source samples around its
 * position (a sinc curve with a Hann window). This low-pass removes the frequencies above
 * half of [to]. Without it, these frequencies come back as wrong lower frequencies.
 */
fun resample(clip: FloatArray, from: Int, to: Int): FloatArray {
    if (from == to || clip.isEmpty()) return clip
    val n = (clip.size.toLong() * to / from).toInt()
    if (to < from) {
        val ratio = to.toDouble() / from          // below 1
        val half = LOW_PASS_ZEROS / ratio         // half width of the curve, in source samples
        return FloatArray(n) { i ->
            val pos = i.toDouble() * from / to
            var sum = 0.0
            var weights = 0.0
            for (k in max(0, ceil(pos - half).toInt())..min(clip.size - 1, (pos + half).toInt())) {
                val x = (k - pos) * ratio
                val sinc = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
                val w = sinc * (0.5 + 0.5 * cos(PI * (k - pos) / half))
                sum += clip[k] * w
                weights += w
            }
            // The division keeps a constant signal at its value, also at the two ends of the clip.
            (sum / weights).toFloat()
        }
    }
    return FloatArray(n) { i ->
        val pos = i.toDouble() * from / to
        val k = min(pos.toInt(), clip.size - 1)
        val f = (pos - k).toFloat()
        clip[k] * (1 - f) + clip[min(k + 1, clip.size - 1)] * f
    }
}

/** All [parts] in order, with [gapSeconds] of silence between two parts. */
fun concat(parts: List<FloatArray>, rate: Int, gapSeconds: Double): FloatArray {
    val gap = (gapSeconds * rate).toInt()
    val out = FloatArray(parts.sumOf { it.size } + gap * max(0, parts.size - 1))
    var at = 0
    for ((i, p) in parts.withIndex()) {
        if (i > 0) at += gap
        p.copyInto(out, at)
        at += p.size
    }
    return out
}

/** One word of the "Word by word" mode. Both slices are played at [targetSeconds]. */
class WordPair(val model: FloatArray, val user: FloatArray, val targetSeconds: Double)

/**
 * Cuts one slice for each word from both clips. The times are seconds from the start of
 * the clip that is passed in. A word without a time in one of the lists is left out.
 */
fun wordPairs(
    model: FloatArray, modelTimes: List<Pair<Double, Double>>,
    user: FloatArray, userTimes: List<Pair<Double, Double>>, rate: Int,
): List<WordPair> = modelTimes.zip(userTimes).map { (m, u) ->
    val ms = slice(model, rate, m.first, m.second)
    val us = slice(user, rate, u.first, u.second)
    WordPair(ms, us, (ms.size + us.size) / 2.0 / rate)
}
