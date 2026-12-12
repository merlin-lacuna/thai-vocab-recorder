package app.thaivocab.practice

import kotlin.math.roundToInt

/**
 * How often one service agrees with the user's scores, in percent (0 to 100).
 * [heard] selects the service's result of an attempt.
 *
 * The service agrees with an attempt when the text matches and the score is 4 or 5, or
 * when the text differs and the score is 1 or 2. Attempts with the score 3, attempts
 * without a score and attempts without a match value (the service failed or was switched
 * off) are left out. Returns null when no attempt is left.
 */
fun agreementPercent(attempts: List<Attempt>, heard: (Attempt) -> Heard): Int? {
    var used = 0
    var agreed = 0
    for (a in attempts) {
        val score = a.score ?: continue
        val match = heard(a).match ?: continue
        if (score == 3) continue
        used++
        if (match == (score >= 4)) agreed++
    }
    return if (used == 0) null else (agreed * 100.0 / used).roundToInt()
}

/** The items of the statistics screen in the order of [weakness]: the weakest item first. */
fun weakestFirst(rows: List<StatRow>): List<StatRow> =
    rows.sortedByDescending { weakness(ItemStats(it.recentScore, it.recentMismatches, it.recentAttempts)) }
