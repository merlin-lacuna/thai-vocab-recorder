package app.thaivocab.practice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgreementTest {
    private fun attempt(score: Int?, elevenlabs: Boolean?, paxa: Boolean? = null) = Attempt(
        "a", "i", "", score, null, Heard(null, elevenlabs, null), Heard(null, paxa, null), null, null,
    )

    private fun elevenlabs(list: List<Attempt>) = agreementPercent(list) { it.elevenlabs }

    @Test fun `a match agrees with the scores 4 and 5`() {
        assertEquals(100, elevenlabs(listOf(attempt(4, true), attempt(5, true))))
        assertEquals(0, elevenlabs(listOf(attempt(1, true), attempt(2, true))))
    }

    @Test fun `a mismatch agrees with the scores 1 and 2`() {
        assertEquals(100, elevenlabs(listOf(attempt(1, false), attempt(2, false))))
        assertEquals(0, elevenlabs(listOf(attempt(4, false), attempt(5, false))))
    }

    @Test fun `the score 3, no score and no match value are left out`() {
        val list = listOf(attempt(3, true), attempt(3, false), attempt(null, true), attempt(5, null), attempt(5, true), attempt(4, false))
        assertEquals(50, elevenlabs(list))
    }

    @Test fun `no usable attempt gives null`() {
        assertNull(elevenlabs(emptyList()))
        assertNull(elevenlabs(listOf(attempt(3, true), attempt(5, null), attempt(null, false))))
    }

    @Test fun `the percent value is rounded`() {
        assertEquals(67, elevenlabs(listOf(attempt(5, true), attempt(5, true), attempt(5, false))))
        assertEquals(33, elevenlabs(listOf(attempt(5, true), attempt(5, false), attempt(5, false))))
    }

    @Test fun `each service is counted from its own match value`() {
        val list = listOf(attempt(5, elevenlabs = true, paxa = false), attempt(1, elevenlabs = true, paxa = false))
        assertEquals(50, elevenlabs(list))
        assertEquals(50, agreementPercent(list) { it.paxa })
        assertEquals(100, agreementPercent(listOf(attempt(1, elevenlabs = null, paxa = false))) { it.paxa })
    }

    private fun row(id: String, recentScore: Double, mismatches: Int, attempts: Int) =
        StatRow(id, "", "", "", attempts, recentScore, recentScore, 0, 0, 0, 0, mismatches, attempts, "")

    @Test fun `weakestFirst puts a low score and many mismatches at the top`() {
        val rows = listOf(row("strong", 5.0, 0, 5), row("weak", 1.5, 4, 5), row("middle", 3.0, 1, 5))
        assertEquals(listOf("weak", "middle", "strong"), weakestFirst(rows).map { it.itemId })
    }
}
