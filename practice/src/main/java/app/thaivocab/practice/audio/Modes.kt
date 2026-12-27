package app.thaivocab.practice.audio

/** The five playback buttons of the practice screen. [label] is the button text. */
enum class Mode(val label: String) {
    THAI("Thai"),
    ME("Me"),
    THAI_THEN_ME("Thai, then me"),
    WORD_BY_WORD("Word by word"),
    OVERLAY("Overlay"),
}

/**
 * One decoded recording (mono, 16 kHz) in two forms.
 * [full] is the file as decoded: the word times from the server count from its first sample,
 * so "Word by word" cuts this form. [trimmed] has no leading silence: all other modes play it.
 */
class Clip(val full: FloatArray) {
    val trimmed: FloatArray = trimStart(full, RATE)
}

/** True when the "Word by word" button can play: a phrase, with times for every word in both clips. */
fun wordByWordAvailable(
    words: Int, thaiTimes: List<Pair<Double, Double>>?, meTimes: List<Pair<Double, Double>>?,
): Boolean = words > 1 && thaiTimes?.size == words && meTimes?.size == words

/** The speed at which [slice] lasts [WordPair.targetSeconds], limited to 0.5..2. */
fun speedFor(slice: FloatArray, pair: WordPair): Float = speedFor(slice.size, pair.targetSeconds)

/** The speed at which [samples] samples last [targetSeconds], limited to 0.5..2. */
fun speedFor(samples: Int, targetSeconds: Double): Float {
    if (targetSeconds <= 0.0) return 1f
    return (samples / RATE.toDouble() / targetSeconds).toFloat().coerceIn(0.5f, 2f)
}

/** The choices for the speed of the Thai recording, in percent. The pitch does not change, so the tones stay the same. */
val THAI_SPEEDS = listOf(100, 75, 50)

/** The choice after [percent]; after the last one, the first one. */
fun nextThaiSpeed(percent: Int): Int = THAI_SPEEDS[(THAI_SPEEDS.indexOf(percent) + 1) % THAI_SPEEDS.size]

/** Silence between the two clips of "Thai, then me", in seconds. */
const val THEN_GAP = 0.3

/** Silence between two parts of [Player.playSequence], in milliseconds. */
const val SEQUENCE_GAP_MS = 250L

/**
 * What one button plays: clips with their speed, in order, for [Player.playSequence].
 * [thaiTimes] and [meTimes] (start and end of each word, in seconds from the start of the
 * untrimmed file) are used by "Word by word" only; without them that mode returns no parts.
 * [speed] is the speed of the Thai recording (1 = normal). "Me" and the second part of "Thai,
 * then me" keep the normal speed. "Word by word" plays both slices of a word slower, so that
 * they still have the same length.
 */
fun parts(
    mode: Mode, thai: Clip, me: Clip,
    thaiTimes: List<Pair<Double, Double>>? = null, meTimes: List<Pair<Double, Double>>? = null,
    speed: Float = 1f,
): List<Pair<FloatArray, Float>> = when (mode) {
    Mode.THAI -> listOf(thai.trimmed to speed)
    Mode.ME -> listOf(me.trimmed to 1f)
    Mode.THAI_THEN_ME ->
        if (speed != 1f) listOf(thai.trimmed to speed, me.trimmed to 1f)
        else listOf(concat(listOf(thai.trimmed, me.trimmed), RATE, THEN_GAP) to 1f)
    Mode.OVERLAY -> listOf(mix(thai.trimmed, me.trimmed) to speed)
    Mode.WORD_BY_WORD ->
        if (thaiTimes == null || meTimes == null) emptyList()
        else wordPairs(thai.full, thaiTimes, me.full, meTimes, RATE).flatMap {
            listOf(it.model to speedFor(it.model, it) * speed, it.user to speedFor(it.user, it) * speed)
        }
}

/**
 * What the "Overlay" button plays: both clips start at the same moment. [meSpeed] is the speed
 * of [me] while [thai] plays at normal speed; a slower Thai speed is a factor for both.
 * [thaiFrom] and [meFrom] are the numbers of the first sample of [thai] and [me] in the
 * untrimmed clips ([Clip.full]).
 */
class OverlayPlan(val thai: FloatArray, val me: FloatArray, val meSpeed: Float, val thaiFrom: Int, val meFrom: Int)

/** Sound kept before the first word and after the last word of an overlay clip, in seconds. */
const val OVERLAY_LEAD = 0.05
const val OVERLAY_TAIL = 0.15

/**
 * The clips for "Overlay".
 * With word times for both clips: each clip is cut from the start of its first word to the
 * end of its last word (plus [OVERLAY_LEAD] and [OVERLAY_TAIL]), so a sound before the first
 * word (a breath, a sigh) is not played and both first words start together. [OverlayPlan.meSpeed]
 * is the speed at which the user's words last as long as the model's words, limited to 0.6..1.6.
 * With a slower Thai [speed], the upper limit is higher by the same factor: a user who speaks
 * slowly together with a slow model is still matched.
 * Without word times: the clips without leading silence, at normal speed.
 */
fun overlay(
    thai: Clip, me: Clip,
    thaiTimes: List<Pair<Double, Double>>? = null, meTimes: List<Pair<Double, Double>>? = null,
    speed: Float = 1f,
): OverlayPlan {
    if (thaiTimes.isNullOrEmpty() || meTimes.isNullOrEmpty()) {
        return OverlayPlan(thai.trimmed, me.trimmed, 1f, thai.full.size - thai.trimmed.size, me.full.size - me.trimmed.size)
    }
    fun start(times: List<Pair<Double, Double>>) = times.first().first - OVERLAY_LEAD
    fun cut(clip: Clip, times: List<Pair<Double, Double>>) =
        slice(clip.full, RATE, start(times), times.last().second + OVERLAY_TAIL)
    fun from(clip: Clip, times: List<Pair<Double, Double>>) =
        sliceRange(clip.full.size, RATE, start(times), times.last().second + OVERLAY_TAIL).first
    val thaiSeconds = thaiTimes.last().second - thaiTimes.first().first
    val meSeconds = meTimes.last().second - meTimes.first().first
    val meSpeed = if (thaiSeconds > 0.0 && meSeconds > 0.0) (meSeconds / thaiSeconds).toFloat().coerceIn(0.6f, 1.6f / speed) else 1f
    return OverlayPlan(cut(thai, thaiTimes), cut(me, meTimes), meSpeed, from(thai, thaiTimes), from(me, meTimes))
}
