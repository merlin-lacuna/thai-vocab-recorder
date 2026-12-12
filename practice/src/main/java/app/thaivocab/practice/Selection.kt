package app.thaivocab.practice

import kotlin.random.Random

/** The last five scored attempts of one item (view practice_stats, "recent" columns). */
data class ItemStats(val recentScore: Double, val recentMismatches: Int, val recentAttempts: Int)

/** 0 = strong, 1 = weak. An item without attempts counts as weak, so new items come up. */
fun weakness(s: ItemStats?): Double {
    if (s == null || s.recentAttempts == 0) return 1.0
    val scorePart = 1.0 - (s.recentScore - 1.0) / 4.0
    val mismatchPart = s.recentMismatches.toDouble() / s.recentAttempts
    return 0.6 * scorePart + 0.4 * mismatchPart
}

/**
 * Picks an item id at random; the chance of an item rises with its weakness.
 * [previous] is left out when another item exists. [ids] must not be empty.
 */
fun pickNext(ids: List<String>, stats: Map<String, ItemStats>, previous: String?, random: Random = Random): String {
    val pool = ids.filter { it != previous }.ifEmpty { ids }
    val weights = pool.map { 0.05 + weakness(stats[it]) }
    var r = random.nextDouble() * weights.sum()
    for ((i, w) in weights.withIndex()) { r -= w; if (r <= 0) return pool[i] }
    return pool.last()
}
