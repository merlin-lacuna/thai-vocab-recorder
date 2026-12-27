package app.thaivocab.practice

import app.thaivocab.core.sync.HttpException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PracticeApiTest {
    @Test fun `itemFromJson reads a prepared phrase`() {
        val item = itemFromJson(JSONObject("""
            {"id":"i1","thai":"ไปกินข้าว","romanization":"bpai gin khâao","english":"go eat","entry_type":"phrase",
             "context":"lesson","teacher":"Boom","native_audio_path":"u1/native/i1.mp3",
             "word_split":["ไป","กิน","ข้าว"],"native_word_times":[[0.1,0.42],[0.42,0.8],[0.8,1]]}
        """))
        assertEquals("i1", item.id)
        assertEquals("ไปกินข้าว", item.thai)
        assertEquals("bpai gin khâao", item.romanization)
        assertEquals("go eat", item.english)
        assertEquals("phrase", item.entryType)
        assertEquals(listOf("ไป", "กิน", "ข้าว"), item.words)
        assertEquals("u1/native/i1.mp3", item.modelPath)
        assertEquals(listOf(0.1 to 0.42, 0.42 to 0.8, 0.8 to 1.0), item.modelWordTimes)
    }

    @Test fun `itemFromJson with null columns gives the whole text as one word`() {
        val item = itemFromJson(JSONObject("""
            {"id":"i2","thai":"ข้าว","romanization":null,"english":null,"entry_type":null,
             "native_audio_path":null,"word_split":null,"native_word_times":null}
        """))
        assertEquals(listOf("ข้าว"), item.words)
        assertEquals("", item.romanization)
        assertEquals("", item.english)
        assertNull(item.entryType)
        assertNull(item.modelPath)
        assertNull(item.modelWordTimes)
    }

    @Test fun `itemFromJson accepts a row without the optional keys`() {
        val item = itemFromJson(JSONObject("""{"id":"i3","thai":"น้ำ"}"""))
        assertEquals(listOf("น้ำ"), item.words)
        assertNull(item.modelWordTimes)
    }

    @Test fun `an empty word_split counts as no split`() {
        assertEquals(listOf("น้ำ"), itemFromJson(JSONObject("""{"id":"i3","thai":"น้ำ","word_split":[]}""")).words)
    }

    @Test fun `timesFromJson refuses a list with an entry that is not a pair of numbers`() {
        assertEquals(listOf(0.0 to 1.5), timesFromJson(JSONArray("[[0,1.5]]")))
        assertNull(timesFromJson(JSONArray("[[0,1.5],[2]]")))
        assertNull(timesFromJson(JSONArray("[[0,1.5],null]")))
        assertNull(timesFromJson(JSONArray("[[0,\"x\"]]")))
        assertNull(timesFromJson(null))
    }

    @Test fun `attemptFromJson reads a processed attempt with a mismatch`() {
        val a = attemptFromJson(JSONObject("""
            {"id":"a1","item_id":"i1","created_at":"2026-12-12T08:00:00+00:00","self_score":4,
             "audio_path":"u1/practice/a1.wav",
             "elevenlabs_text":"ไปกินข้าว","elevenlabs_match":true,"elevenlabs_error":null,
             "paxa_text":"ไปกินเขา","paxa_match":false,"paxa_error":null,
             "explanation":"The tone of the last word was rising.","word_times":[[0,0.5],[0.5,1.1],[1.1,1.6]]}
        """))
        assertEquals("a1", a.id)
        assertEquals("i1", a.itemId)
        assertEquals("2026-12-12T08:00:00+00:00", a.createdAt)
        assertEquals(4, a.score)
        assertEquals("u1/practice/a1.wav", a.audioPath)
        assertEquals(Heard("ไปกินข้าว", true, null), a.elevenlabs)
        assertEquals(Heard("ไปกินเขา", false, null), a.paxa)
        assertEquals("The tone of the last word was rising.", a.explanation)
        assertEquals(listOf(0.0 to 0.5, 0.5 to 1.1, 1.1 to 1.6), a.wordTimes)
    }

    @Test fun `attemptFromJson reads a new attempt, a failed service and a deleted clip`() {
        val a = attemptFromJson(JSONObject("""
            {"id":"a2","item_id":"i1","created_at":"2026-12-12T08:00:00+00:00","self_score":null,"audio_path":null,
             "elevenlabs_text":null,"elevenlabs_match":null,"elevenlabs_error":"ElevenLabs 500",
             "paxa_text":null,"paxa_match":null,"paxa_error":null,"explanation":null,"word_times":null}
        """))
        assertNull(a.score)
        assertNull(a.audioPath)
        assertEquals(Heard(null, null, "ElevenLabs 500"), a.elevenlabs)
        assertEquals(Heard(null, null, null), a.paxa)
        assertNull(a.explanation)
        assertNull(a.wordTimes)
    }

    @Test fun `statsFromJson gives the recent columns by item id`() {
        val stats = statsFromJson(JSONArray("""
            [{"item_id":"i1","attempts":7,"avg_score":3.57,"recent_score":4.2,"recent_mismatches":1,"recent_attempts":5},
             {"item_id":"i2","attempts":1,"avg_score":2,"recent_score":2,"recent_mismatches":0,"recent_attempts":1}]
        """))
        assertEquals(mapOf("i1" to ItemStats(4.2, 1, 5), "i2" to ItemStats(2.0, 0, 1)), stats)
    }

    @Test fun `statRowsFromJson joins the statistics with the item texts and keeps the order`() {
        val stats = JSONArray("""
            [{"item_id":"i2","attempts":1,"avg_score":2,"recent_score":2,"elevenlabs_matches":0,"elevenlabs_checked":1,
              "paxa_matches":1,"paxa_checked":1,"recent_mismatches":1,"recent_attempts":1,"last_attempt_at":"2026-12-12T09:00:00+00:00"},
             {"item_id":"gone","attempts":3,"avg_score":3,"recent_score":3,"elevenlabs_matches":0,"elevenlabs_checked":0,
              "paxa_matches":0,"paxa_checked":0,"recent_mismatches":0,"recent_attempts":3,"last_attempt_at":"2026-12-11T09:00:00+00:00"},
             {"item_id":"i1","attempts":7,"avg_score":3.57,"recent_score":4.2,"elevenlabs_matches":5,"elevenlabs_checked":7,
              "paxa_matches":6,"paxa_checked":6,"recent_mismatches":1,"recent_attempts":5,"last_attempt_at":"2026-12-10T09:00:00+00:00"}]
        """)
        val items = JSONArray("""
            [{"id":"i1","thai":"ไปกินข้าว","romanization":"bpai gin khâao","english":"go eat"},
             {"id":"i2","thai":"ข้าว","romanization":null,"english":null}]
        """)
        val rows = statRowsFromJson(stats, items)
        assertEquals(listOf("i2", "i1"), rows.map { it.itemId })   // "gone" has no item row: left out
        assertEquals(
            StatRow("i1", "ไปกินข้าว", "bpai gin khâao", "go eat", 7, 3.57, 4.2, 5, 7, 6, 6, 1, 5, "2026-12-10T09:00:00+00:00"),
            rows[1],
        )
        assertEquals("", rows[0].english)
    }

    @Test fun `errorText takes the server's error field, or the status code`() {
        assertEquals("Paxa 429: slow down", errorText(502, """{"error":"Paxa 429: slow down"}"""))
        assertEquals("HTTP 500", errorText(500, "<html>Internal Server Error</html>"))
        assertEquals("HTTP 404", errorText(404, ""))
        assertEquals("row violates policy", errorText(403, """{"code":"42501","message":"row violates policy"}"""))
    }

    @Test fun `attemptPath puts the clip in the user's practice folder`() {
        assertEquals("u1/practice/a1.wav", attemptPath("u1", "a1"))
    }

    @Test fun `modelFileName has the item id, eight digits from the path, and the file type of the path`() {
        assertTrue(Regex("i1-[0-9a-f]{8}\\.mp3").matches(modelFileName("i1", "u1/native/i1-2026.mp3")))
        assertTrue(Regex("i1-[0-9a-f]{8}\\.wav").matches(modelFileName("i1", "u1/native/i1.WAV")))
        assertTrue(Regex("i1-[0-9a-f]{8}\\.bin").matches(modelFileName("i1", "u1/native/clip")))
        assertTrue(Regex("i1-[0-9a-f]{8}\\.bin").matches(modelFileName("i1", "u1/na.tive/clip")))
    }

    @Test fun `modelFileName changes when the storage path changes`() {
        val first = modelFileName("i1", "u1/native/i1.mp3")
        assertEquals(first, modelFileName("i1", "u1/native/i1.mp3"))
        assertTrue(first != modelFileName("i1", "u1/native/i1-2.mp3"))
        assertTrue(first != modelFileName("i1", "u1/practice-model/i1.mp3"))
    }

    @Test fun `itemQuery reads one page of ids from vocab_active with the label filter`() {
        val q = itemQuery(listOf("Boom"), offset = 1000)
        assertTrue(q.startsWith("select=id&thai=not.is.null&duplicate_of=is.null&order=id&limit=1000&offset=1000&or="))
        assertEquals(
            "select=id&thai=not.is.null&duplicate_of=is.null&order=id&limit=1000&offset=0",
            itemQuery(emptyList(), offset = 0),
        )
    }

    @Test fun `itemQuery with phrases only adds the entry type filter to the label filter`() {
        assertEquals(
            "select=id&thai=not.is.null&duplicate_of=is.null&order=id&limit=1000&offset=0&entry_type=eq.phrase",
            itemQuery(emptyList(), offset = 0, phrasesOnly = true),
        )
        val q = itemQuery(listOf("Boom"), offset = 0, phrasesOnly = true)
        assertEquals(itemQuery(emptyList(), 0, phrasesOnly = true) + itemQuery(listOf("Boom"), 0).substringAfter("offset=0"), q)
        assertTrue(q.contains("&entry_type=eq.phrase&or="))
        assertEquals(itemQuery(listOf("Boom"), 0), itemQuery(listOf("Boom"), 0, phrasesOnly = false))
    }

    @Test fun `scoredAttemptsQuery reads one page of scored rows with the columns of the summary`() {
        assertEquals(
            "select=id,item_id,created_at,self_score,elevenlabs_match,paxa_match&self_score=not.is.null" +
                "&order=created_at.desc,id&limit=1000&offset=2000",
            scoredAttemptsQuery(2000),
        )
    }

    @Test fun `after a 401 the call runs one more time with a new token`() = runBlocking {
        val tokens = ArrayDeque(listOf("old", "new"))
        var forgotten = 0
        val used = mutableListOf<String>()
        val answer = withNewTokenAfter401({ tokens.removeFirst() }, { forgotten++ }) { token ->
            used += token
            if (token == "old") throw HttpException(401, "{}")
            "rows"
        }
        assertEquals("rows", answer)
        assertEquals(listOf("old", "new"), used)
        assertEquals(1, forgotten)
    }

    @Test fun `a second 401 and other error codes go to the caller without another call`() = runBlocking {
        var calls = 0
        val twice = runCatching { withNewTokenAfter401({ "t" }, {}) { calls++; throw HttpException(401, "{}") } }
        assertEquals(401, (twice.exceptionOrNull() as HttpException).code)
        assertEquals(2, calls)

        calls = 0
        val other = runCatching { withNewTokenAfter401({ "t" }, {}) { calls++; throw HttpException(500, "{}") } }
        assertEquals(500, (other.exceptionOrNull() as HttpException).code)
        assertEquals(1, calls)
    }

    @Test fun `attemptFromJson reads a row with the columns of the summary only`() {
        val a = attemptFromJson(JSONObject(
            """{"id":"a1","item_id":"i1","created_at":"2026-12-12T08:00:00+00:00","self_score":5,"elevenlabs_match":true,"paxa_match":null}""",
        ))
        assertEquals(5, a.score)
        assertEquals(true, a.elevenlabs.match)
        assertNull(a.paxa.match)
        assertNull(a.audioPath)
    }

    // --- Pronunciation list ---

    @Test fun `the query of the pronunciation list has no condition on the state of the word`() {
        val q = itemQuery(emptyList(), 0, listOnly = true)
        assertEquals("select=id&order=id&limit=$PAGE&offset=0", q)
        assertTrue("entry_type=eq.phrase" in itemQuery(emptyList(), 0, phrasesOnly = true, listOnly = true))
        assertTrue("Boom" in itemQuery(listOf("Boom"), 0, listOnly = true))
    }

    @Test fun `search finds Thai, romanization and English`() {
        val words = listOf(Word("1", "น้ำ", "náam", "Water"), Word("2", "ไฟ", "fai", "fire"))
        assertEquals(words, search(words, "  "))
        assertEquals(listOf(words[0]), search(words, "น้ำ"))
        assertEquals(listOf(words[0]), search(words, " water "))
        assertEquals(listOf(words[1]), search(words, "FAI"))
        assertEquals(emptyList<Word>(), search(words, "x"))
    }

    @Test fun `wordFromJson reads empty columns as empty text`() {
        assertEquals(Word("1", "น้ำ", "", ""), wordFromJson(JSONObject("""{"id":"1","thai":"น้ำ","romanization":null,"english":null}""")))
    }
}
