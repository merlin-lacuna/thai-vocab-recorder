package app.thaivocab.practice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SelectionTest {
    private fun stats(score: Double, mismatches: Int, attempts: Int) = ItemStats(score, mismatches, attempts)

    @Test fun `an item without attempts has the highest weakness`() {
        assertEquals(1.0, weakness(null), 1e-9)
    }

    @Test fun `score 5 without mismatches has weakness 0`() {
        assertEquals(0.0, weakness(stats(5.0, 0, 5)), 1e-9)
    }

    @Test fun `score 1 with only mismatches has weakness 1`() {
        assertEquals(1.0, weakness(stats(1.0, 5, 5)), 1e-9)
    }

    @Test fun `score counts 60 percent and mismatches 40 percent`() {
        // score 3 -> 0.5 * 0.6 = 0.30; 2 of 4 mismatches -> 0.5 * 0.4 = 0.20
        assertEquals(0.5, weakness(stats(3.0, 2, 4)), 1e-9)
    }

    @Test fun `weak items are picked more often than strong items`() {
        val all = mapOf("weak" to stats(1.0, 5, 5), "strong" to stats(5.0, 0, 5))
        val random = Random(1)
        val picks = List(1000) { pickNext(listOf("weak", "strong"), all, null, random) }
        assertTrue(picks.count { it == "weak" } > 900)
    }

    @Test fun `the previous item is not picked again when another item exists`() {
        val random = Random(1)
        repeat(50) { assertEquals("b", pickNext(listOf("a", "b"), emptyMap(), "a", random)) }
    }

    @Test fun `a single item is picked even when it was the previous item`() {
        assertEquals("a", pickNext(listOf("a"), emptyMap(), "a", Random(1)))
    }
}
