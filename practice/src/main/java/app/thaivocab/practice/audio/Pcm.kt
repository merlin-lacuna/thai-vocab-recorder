package app.thaivocab.practice.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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
    val from = min(clip.size, max(0, (start * rate).toInt()))
    val to = min(clip.size, max(from, (end * rate).toInt()))
    return clip.copyOfRange(from, to)
}

/** Linear resampling; enough for speech playback. */
fun resample(clip: FloatArray, from: Int, to: Int): FloatArray {
    if (from == to || clip.isEmpty()) return clip
    val n = (clip.size.toLong() * to / from).toInt()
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
