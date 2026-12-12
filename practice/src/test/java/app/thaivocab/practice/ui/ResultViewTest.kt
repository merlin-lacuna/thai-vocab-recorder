package app.thaivocab.practice.ui

import app.thaivocab.practice.Attempt
import app.thaivocab.practice.Heard
import app.thaivocab.practice.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultViewTest {
    private val item = Item("i1", "ข้าว", "khâao", "rice", "word", listOf("ข้าว"), null, null)
    private val off = Heard(null, null, null)

    private fun attempt(elevenlabs: Heard, paxa: Heard, explanation: String? = null) =
        Attempt("a1", "i1", "2026-12-12T08:00:00+00:00", null, "u/practice/a1.wav", elevenlabs, paxa, explanation, null)

    private val answered = attempt(Heard("ข้าว", true, null), Heard("เข้า", false, null), "The tone was wrong.")

    @Test fun `before the score, an answer from the server stays hidden`() {
        assertEquals(ResultView.Hidden, resultView(Screen.Round(item, Phase.Listen, attempt = answered)))
        assertEquals(ResultView.Hidden, resultView(Screen.Round(item, Phase.Compare, attempt = answered)))
    }

    @Test fun `before the score, an error from the server stays hidden`() {
        assertEquals(ResultView.Hidden, resultView(Screen.Round(item, Phase.Compare, serverError = "HTTP 500")))
        assertEquals(ResultView.Hidden, resultView(Screen.Round(item, Phase.Compare, attempt = answered, serverError = "HTTP 500")))
    }

    @Test fun `a round without a score value shows nothing, in every phase`() {
        for (phase in Phase.entries) {
            assertEquals(ResultView.Hidden, resultView(Screen.Round(item, phase, score = null, attempt = answered)))
        }
    }

    @Test fun `after the score, the screen waits while the server has not answered`() {
        assertEquals(ResultView.Waiting, resultView(Screen.Round(item, Phase.Scored, score = 4)))
    }

    @Test fun `after the score, both texts and the explanation are shown`() {
        val v = resultView(Screen.Round(item, Phase.Scored, score = 4, attempt = answered)) as ResultView.Shown
        assertEquals(
            listOf(HeardLine("ElevenLabs", "ข้าว", true, null), HeardLine("Paxa", "เข้า", false, null)),
            v.lines,
        )
        assertEquals("The tone was wrong.", v.explanation)
        assertNull(v.error)
    }

    @Test fun `a failed service shows its error text`() {
        val a = attempt(Heard("ข้าว", true, null), Heard(null, null, "Paxa: HTTP 503"))
        val v = resultView(Screen.Round(item, Phase.Scored, score = 5, attempt = a)) as ResultView.Shown
        assertEquals(HeardLine("Paxa", null, null, "Paxa: HTTP 503"), v.lines[1])
        assertNull(v.explanation)
    }

    @Test fun `a service that was switched off has no line`() {
        val a = attempt(off, Heard("ข้าว", true, null), explanation = " ")
        val v = resultView(Screen.Round(item, Phase.Scored, score = 5, attempt = a)) as ResultView.Shown
        assertEquals(listOf("Paxa"), v.lines.map { it.service })
        assertNull(v.explanation)
    }

    @Test fun `after the score, a failed save shows the error`() {
        assertEquals(
            ResultView.Failed("No connection to the server."),
            resultView(Screen.Round(item, Phase.Scored, score = 2, serverError = "No connection to the server.")),
        )
    }

    @Test fun `a change of the score keeps the texts on the screen`() {
        val v = resultView(Screen.Round(item, Phase.Scored, score = 2, changeScore = true, attempt = answered))
        assertTrue(v is ResultView.Shown)
    }

    @Test fun `an attempt row without a score has no marks, also with results and errors from the server`() {
        assertEquals(emptyList<RowMark>(), rowMarks(answered))
        assertEquals(emptyList<RowMark>(), rowMarks(attempt(Heard(null, null, "HTTP 503"), Heard("ข้าว", true, null))))
    }

    @Test fun `an attempt row with a score has the marks of both services`() {
        assertEquals(listOf(RowMark("ElevenLabs", true), RowMark("Paxa", false)), rowMarks(answered.copy(score = 2)))
    }

    @Test fun `an attempt row with a score shows a failed service and leaves out a service that was switched off`() {
        val a = attempt(Heard(null, null, "HTTP 503"), off).copy(score = 4)
        assertEquals(listOf(RowMark("ElevenLabs", null)), rowMarks(a))
    }

    @Test fun `an error after the answer is shown with the texts`() {
        val v = resultView(Screen.Round(item, Phase.Scored, score = 2, attempt = answered, serverError = "HTTP 500")) as ResultView.Shown
        assertEquals("HTTP 500", v.error)
        assertTrue(v.lines.isNotEmpty())
    }

    @Test fun `the text for an empty item list names the filters that are on`() {
        assertEquals("No items with Thai text. Add words in the recorder app.", emptyMessage(labels = false, phrasesOnly = false))
        assertEquals("No items for the selected labels. Select other labels.", emptyMessage(labels = true, phrasesOnly = false))
        assertTrue(emptyMessage(labels = true, phrasesOnly = true).startsWith("No phrases with these labels."))
        assertTrue(emptyMessage(labels = false, phrasesOnly = true).startsWith("No phrases with Thai text."))
    }
}
