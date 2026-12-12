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
fun speedFor(slice: FloatArray, pair: WordPair): Float {
    if (pair.targetSeconds <= 0.0) return 1f
    return (slice.size / RATE.toDouble() / pair.targetSeconds).toFloat().coerceIn(0.5f, 2f)
}

/**
 * What one button plays: clips with their speed, in order, for [Player.playSequence].
 * [thaiTimes] and [meTimes] (start and end of each word, in seconds from the start of the
 * untrimmed file) are used by "Word by word" only; without them that mode returns no parts.
 */
fun parts(
    mode: Mode, thai: Clip, me: Clip,
    thaiTimes: List<Pair<Double, Double>>? = null, meTimes: List<Pair<Double, Double>>? = null,
): List<Pair<FloatArray, Float>> = when (mode) {
    Mode.THAI -> listOf(thai.trimmed to 1f)
    Mode.ME -> listOf(me.trimmed to 1f)
    Mode.THAI_THEN_ME -> listOf(concat(listOf(thai.trimmed, me.trimmed), RATE, 0.3) to 1f)
    Mode.OVERLAY -> listOf(mix(thai.trimmed, me.trimmed) to 1f)
    Mode.WORD_BY_WORD ->
        if (thaiTimes == null || meTimes == null) emptyList()
        else wordPairs(thai.full, thaiTimes, me.full, meTimes, RATE).flatMap {
            listOf(it.model to speedFor(it.model, it), it.user to speedFor(it.user, it))
        }
}
