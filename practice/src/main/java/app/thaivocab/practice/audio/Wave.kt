package app.thaivocab.practice.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Pure functions for the sound wave drawing of the practice screen and for its playhead.

/** Number of bars across the full width of the sound wave drawing. */
const val WAVE_BUCKETS = 120

/**
 * The largest absolute sample of each of [buckets] parts of [clip] of the same length, 0..1.
 * An empty clip gives zeros.
 */
fun peaks(clip: FloatArray, buckets: Int): FloatArray {
    if (buckets <= 0) return FloatArray(0)
    if (clip.isEmpty()) return FloatArray(buckets)
    return FloatArray(buckets) { b ->
        val from = (b.toLong() * clip.size / buckets).toInt()
        // A clip with fewer samples than buckets: each bucket reads one sample.
        val to = max(from + 1, ((b + 1).toLong() * clip.size / buckets).toInt())
        var top = 0f
        for (i in from until min(to, clip.size)) top = max(top, abs(clip[i]))
        min(top, 1f)
    }
}

/**
 * The part of one clip that the drawing shows, in samples of the untrimmed clip ([Clip.full]).
 * [full] is the length of the untrimmed clip and [trimmed] the length of [Clip.trimmed] (its
 * last samples). The drawing shows [size] samples from the sample [from].
 */
data class ClipSpan(val full: Int, val trimmed: Int, val from: Int, val size: Int)

/**
 * The time axis of the drawing. Both clips start at its left end. One second of [me] has the
 * width of 1 / [meSpeed] seconds, as in the "Overlay" sound. [me] is null before a recording.
 */
data class WaveAxis(val thai: ClipSpan, val me: ClipSpan?, val meSpeed: Float = 1f) {
    private val thaiSeconds: Double get() = thai.size / RATE.toDouble()
    private val meSeconds: Double get() = (me?.size ?: 0) / RATE.toDouble() / meSpeed

    /** The length of the axis: the length of the clip that ends last. */
    val seconds: Double get() = max(thaiSeconds, meSeconds)

    /** The place of the sample [sample] of the untrimmed Thai clip on the axis, 0..1, limited to the drawn part. */
    fun thaiAt(sample: Int): Float = at((sample - thai.from).coerceIn(0, thai.size) / RATE.toDouble())

    /** The place of the sample [sample] of the untrimmed recording of the user on the axis, 0..1, limited to the drawn part. */
    fun meAt(sample: Int): Float {
        val span = me ?: return 0f
        return at((sample - span.from).coerceIn(0, span.size) / RATE.toDouble() / meSpeed)
    }

    private fun at(axisSeconds: Double): Float = if (seconds <= 0.0) 0f else (axisSeconds / seconds).toFloat().coerceIn(0f, 1f)
}

/**
 * The data of the drawing: the axis and the bar heights (see [peaks]) of each clip. A full
 * axis has `buckets` bars; the clip that ends first has fewer bars.
 */
class WaveDrawing(val axis: WaveAxis, val thai: FloatArray, val me: FloatArray?)

/**
 * The drawing for one round.
 * Without [me]: the Thai clip without leading silence.
 * With [me]: the two clips of [overlay], so the drawing shows what the "Overlay" button plays.
 */
fun waveDrawing(
    thai: Clip, me: Clip?,
    thaiTimes: List<Pair<Double, Double>>? = null, meTimes: List<Pair<Double, Double>>? = null,
    buckets: Int = WAVE_BUCKETS, speed: Float = 1f,
): WaveDrawing {
    if (me == null) {
        val axis = WaveAxis(ClipSpan(thai.full.size, thai.trimmed.size, thai.full.size - thai.trimmed.size, thai.trimmed.size), null)
        return WaveDrawing(axis, peaks(thai.trimmed, buckets), null)
    }
    val plan = overlay(thai, me, thaiTimes, meTimes, speed)
    val axis = WaveAxis(
        ClipSpan(thai.full.size, thai.trimmed.size, plan.thaiFrom, plan.thai.size),
        ClipSpan(me.full.size, me.trimmed.size, plan.meFrom, plan.me.size),
        plan.meSpeed,
    )
    fun bars(clip: FloatArray, end: Float) = peaks(clip, (buckets * end).roundToInt().coerceIn(1, buckets))
    return WaveDrawing(
        axis,
        bars(plan.thai, axis.thaiAt(plan.thaiFrom + plan.thai.size)),
        bars(plan.me, axis.meAt(plan.meFrom + plan.me.size)),
    )
}

/** The wave that a playhead segment belongs to. [BOTH]: the two clips play at the same moment. */
enum class Track { THAI, ME, BOTH }

/**
 * One movement of the playhead: from [from] to [to] (places on the axis, 0..1) in
 * [durationMs], starting [startMs] after the start of the sound. [from] = [to]: the playhead
 * does not move. [part] is the number of the part of `Player.playSequence` that plays then.
 */
data class Segment(val track: Track, val from: Float, val to: Float, val startMs: Long, val durationMs: Long, val part: Int = 0)

private fun ms(samples: Int, speed: Float = 1f): Long = (samples * 1000.0 / RATE / speed).roundToLong()

/**
 * The movements of the playhead for the sound of one playback button, in the order of the sound.
 * The times are the same as in [parts] and [overlay]: the length of a clip in seconds divided
 * by its speed, and [gapMs] between two parts of `Player.playSequence`.
 *
 * "Thai" and "Me" play the clip without leading silence. That clip can start before and end
 * after the part in the drawing: the playhead waits at the left end and at the right end of the wave.
 * [speed] is the speed of the Thai recording, as in [parts].
 * "Word by word" needs [thaiTimes] and [meTimes]; without them it returns no segment.
 */
fun timeline(
    mode: Mode, axis: WaveAxis,
    thaiTimes: List<Pair<Double, Double>>? = null, meTimes: List<Pair<Double, Double>>? = null,
    gapMs: Long = SEQUENCE_GAP_MS, speed: Float = 1f,
): List<Segment> {
    val me = axis.me
    val segments = when (mode) {
        Mode.THAI -> whole(Track.THAI, axis.thai, axis::thaiAt, 0, speed)
        Mode.ME -> if (me == null) emptyList() else whole(Track.ME, me, axis::meAt, 0)
        Mode.THAI_THEN_ME ->
            if (me == null) emptyList()
            else if (speed != 1f) whole(Track.THAI, axis.thai, axis::thaiAt, 0, speed) +
                whole(Track.ME, me, axis::meAt, ms(axis.thai.trimmed, speed) + gapMs, part = 1)
            else whole(Track.THAI, axis.thai, axis::thaiAt, 0) +
                whole(Track.ME, me, axis::meAt, ms(axis.thai.trimmed) + (THEN_GAP * 1000).toLong())
        Mode.OVERLAY -> listOf(Segment(Track.BOTH, 0f, 1f, 0, (axis.seconds * 1000 / speed).roundToLong()))
        Mode.WORD_BY_WORD -> if (me == null || thaiTimes == null || meTimes == null) emptyList() else {
            var at = 0L
            var part = 0
            thaiTimes.zip(meTimes).flatMap { (m, u) ->
                val (mFrom, mTo) = sliceRange(axis.thai.full, RATE, m.first, m.second)
                val (uFrom, uTo) = sliceRange(me.full, RATE, u.first, u.second)
                val target = (mTo - mFrom + uTo - uFrom) / 2.0 / RATE
                listOf(
                    Triple(Track.THAI, axis.thaiAt(mFrom) to axis.thaiAt(mTo), mTo - mFrom),
                    Triple(Track.ME, axis.meAt(uFrom) to axis.meAt(uTo), uTo - uFrom),
                ).map { (track, span, samples) ->
                    val duration = ms(samples, speedFor(samples, target) * speed)
                    Segment(track, span.first, span.second, at, duration, part++).also { at += duration + gapMs }
                }
            }
        }
    }
    return segments.filter { it.durationMs > 0 }
}

/**
 * The segments for a clip that plays without its leading silence, from [startMs]: a wait at
 * the left end while the sound before the drawn part plays, the movement through the drawn
 * part, and a wait at the right end while the sound after the drawn part plays.
 */
private fun whole(track: Track, span: ClipSpan, at: (Int) -> Float, startMs: Long, speed: Float = 1f, part: Int = 0): List<Segment> {
    val first = span.full - span.trimmed            // the first sample that plays
    val from = span.from.coerceIn(first, span.full)  // the drawn part that plays: from..to
    val to = (span.from + span.size).coerceIn(from, span.full)
    val before = ms(from - first, speed)
    val moving = ms(to - from, speed)
    return listOf(
        Segment(track, at(from), at(from), startMs, before, part),
        Segment(track, at(from), at(to), startMs + before, moving, part),
        Segment(track, at(to), at(to), startMs + before + moving, ms(span.full - to, speed), part),
    )
}

/** The place of the playhead: on the wave [track], at [fraction] of the axis (0..1). */
data class PlayheadAt(val track: Track, val fraction: Float)

/**
 * The place of the playhead [elapsedMs] after the start of the sound. Null before the first
 * segment, between two segments (silence) and after the last segment: no playhead is drawn.
 */
fun playheadAt(segments: List<Segment>, elapsedMs: Long): PlayheadAt? {
    val s = segments.firstOrNull { elapsedMs >= it.startMs && elapsedMs < it.startMs + it.durationMs } ?: return null
    val done = (elapsedMs - s.startMs).toFloat() / s.durationMs
    return PlayheadAt(s.track, s.from + (s.to - s.from) * done)
}
