package app.thaivocab.core.sync

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URLDecoder

class LabelsTest {
    @Test fun `no labels give no filter`() {
        assertNull(labelFilter(emptyList()))
        assertNull(labelFilter(listOf(" ")))
    }

    @Test fun `each label matches the column context or the column teacher`() {
        val q = labelFilter(listOf("field", "Boom"))!!
        assertEquals(
            "or=(context.eq.\"field\",teacher.eq.\"field\",context.eq.\"Boom\",teacher.eq.\"Boom\")",
            URLDecoder.decode(q, "UTF-8"),
        )
    }

    @Test fun `the filter is URL-encoded and has no characters that end the value`() {
        val q = labelFilter(listOf("my \"best\" (new), words"))!!
        assertEquals("or=(context.eq.\"my best new words\",teacher.eq.\"my best new words\")", URLDecoder.decode(q, "UTF-8"))
        assertEquals(false, q.removePrefix("or=").any { it == ' ' || it == '"' || it == '(' || it == '&' })
    }

    @Test fun `built-in labels come first, with the teacher name as the value of a lesson label`() {
        val rows = JSONArray("""[{"key":"market","label":"Market","hidden":false,"sort_order":1}]""")
        val all = labelOptions(rows)
        assertEquals(
            listOf("field", "wondering", "lingping_club", "Boom", "Ae", "market"),
            all.map { it.value },
        )
        assertEquals(LabelOption("Boom", "Kru Boom"), all[3])
        assertEquals(LabelOption("market", "Market"), all.last())
    }
}
