package app.thaivocab.practice

import android.content.Context
import app.thaivocab.core.sync.HttpException
import app.thaivocab.core.sync.Login
import app.thaivocab.core.sync.SupabaseApi
import app.thaivocab.practice.audio.THAI_SPEEDS
import app.thaivocab.practice.ui.AttemptApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate

/** One row of pronunciation_items, with the parts that the function "practice" prepares. */
data class Item(
    val id: String, val thai: String, val romanization: String, val english: String,
    /** "word" or "phrase" (column entry_type). */
    val entryType: String?,
    /** Column word_split; the whole text as one entry while the column is empty. */
    val words: List<String>,
    /** Path of the model recording in the bucket (column native_audio_path). */
    val modelPath: String?,
    /** Start and end of each word in the model recording, in seconds from the start of the file. */
    val modelWordTimes: List<Pair<Double, Double>>?,
    /** The user's note of the entry (column note). */
    val note: String = "",
)

/** One row of practice_attempts. */
data class Attempt(
    val id: String, val itemId: String, val createdAt: String, val score: Int?,
    /** Path of the clip in the bucket; null after the server deleted the clip. */
    val audioPath: String?,
    val elevenlabs: Heard, val paxa: Heard, val explanation: String?,
    /** Start and end of each word in the attempt clip, in seconds from the start of the file. */
    val wordTimes: List<Pair<Double, Double>>?,
)

/** What one service returned: the text and the match mark, or the error text. */
data class Heard(val text: String?, val match: Boolean?, val error: String?)

/** One line of the statistics screen: an item with its columns of the view practice_stats. */
data class StatRow(
    val itemId: String, val thai: String, val romanization: String, val english: String,
    val attempts: Int, val avgScore: Double, val recentScore: Double,
    val elevenlabsMatches: Int, val elevenlabsChecked: Int,
    val paxaMatches: Int, val paxaChecked: Int,
    val recentMismatches: Int, val recentAttempts: Int,
    val lastAttemptAt: String,
)

/** A word of the vocabulary or of the pronunciation list, for the screen "My list". */
data class Word(
    val id: String, val thai: String, val romanization: String, val english: String,
    /** The user's note, for example the similar words that a phrase trains. */
    val note: String = "",
)

// --- JSON to data classes (pure functions) ---

private fun JSONObject.text(key: String): String? = if (isNull(key)) null else getString(key)
/** The column note; rows of the vocabulary do not have it. */
private fun JSONObject.noteText(): String = if (has("note")) text("note") ?: "" else ""
private fun JSONObject.bool(key: String): Boolean? = if (isNull(key)) null else getBoolean(key)

/** `[[start, end], ...]` as pairs of seconds. Null for no value or for an entry that is not two numbers. */
fun timesFromJson(a: JSONArray?): List<Pair<Double, Double>>? {
    if (a == null) return null
    return List(a.length()) { i ->
        val pair = a.optJSONArray(i) ?: return null
        val start = pair.optDouble(0)
        val end = pair.optDouble(1)
        if (pair.length() != 2 || start.isNaN() || end.isNaN()) return null
        start to end
    }
}

fun itemFromJson(o: JSONObject): Item {
    val thai = o.text("thai") ?: ""
    val split = o.optJSONArray("word_split")
    val words = if (split == null) emptyList() else List(split.length()) { split.optString(it) }.filter { it.isNotEmpty() }
    return Item(
        id = o.getString("id"),
        thai = thai,
        romanization = o.text("romanization") ?: "",
        english = o.text("english") ?: "",
        entryType = o.text("entry_type"),
        words = words.ifEmpty { listOf(thai) },
        modelPath = o.text("native_audio_path"),
        modelWordTimes = timesFromJson(o.optJSONArray("native_word_times")),
        note = o.noteText(),
    )
}

fun attemptFromJson(o: JSONObject): Attempt = Attempt(
    id = o.getString("id"),
    itemId = o.getString("item_id"),
    createdAt = o.text("created_at") ?: "",
    score = if (o.isNull("self_score")) null else o.getInt("self_score"),
    audioPath = o.text("audio_path"),
    elevenlabs = Heard(o.text("elevenlabs_text"), o.bool("elevenlabs_match"), o.text("elevenlabs_error")),
    paxa = Heard(o.text("paxa_text"), o.bool("paxa_match"), o.text("paxa_error")),
    explanation = o.text("explanation"),
    wordTimes = timesFromJson(o.optJSONArray("word_times")),
)

/** Rows of the view practice_stats, as the input of [weakness], by item id. */
fun statsFromJson(rows: JSONArray): Map<String, ItemStats> = (0 until rows.length()).associate { i ->
    val o = rows.getJSONObject(i)
    o.getString("item_id") to ItemStats(o.optDouble("recent_score", 0.0), o.optInt("recent_mismatches"), o.optInt("recent_attempts"))
}

/**
 * Rows of practice_stats joined with rows of pronunciation_items (id, thai, romanization, english).
 * The order of [stats] is kept. A statistics row without an item row is left out.
 */
fun statRowsFromJson(stats: JSONArray, items: JSONArray): List<StatRow> {
    val byId = (0 until items.length()).map { items.getJSONObject(it) }.associateBy { it.getString("id") }
    return (0 until stats.length()).mapNotNull { i ->
        val s = stats.getJSONObject(i)
        val item = byId[s.getString("item_id")] ?: return@mapNotNull null
        StatRow(
            itemId = s.getString("item_id"),
            thai = item.text("thai") ?: "", romanization = item.text("romanization") ?: "", english = item.text("english") ?: "",
            attempts = s.optInt("attempts"),
            avgScore = s.optDouble("avg_score", 0.0), recentScore = s.optDouble("recent_score", 0.0),
            elevenlabsMatches = s.optInt("elevenlabs_matches"), elevenlabsChecked = s.optInt("elevenlabs_checked"),
            paxaMatches = s.optInt("paxa_matches"), paxaChecked = s.optInt("paxa_checked"),
            recentMismatches = s.optInt("recent_mismatches"), recentAttempts = s.optInt("recent_attempts"),
            lastAttemptAt = s.text("last_attempt_at") ?: "",
        )
    }
}

/** The message of a failed call: the field "error" (Edge Function) or "message" (REST API), else the status code. */
fun errorText(code: Int, body: String): String {
    val json = runCatching { JSONObject(body) }.getOrNull()
    return json?.text("error")?.ifBlank { null } ?: json?.text("message")?.ifBlank { null } ?: "HTTP $code"
}

/** Path of an attempt clip in the bucket. The server's clean-up removes clips in this folder only. */
fun attemptPath(userId: String, attemptId: String) = "$userId/practice/$attemptId.wav"

/**
 * File name of the cached model clip: the item id, eight hexadecimal digits calculated from
 * [path], and the file type of [path] ("bin" when the path has none). An item with a new
 * storage path gets a new file name, so the cached clip of the old path is not used.
 */
fun modelFileName(itemId: String, path: String): String {
    val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
    return "$itemId-${"%08x".format(path.hashCode())}.${ext.ifEmpty { "bin" }}"
}

/**
 * Runs [block] with the access token from [token]. After an answer with the status 401
 * (the server refused the token), [forget] runs and [block] runs one more time with a new
 * token from [token]. A second 401, and every other failure, goes to the caller.
 */
suspend fun <T> withNewTokenAfter401(token: suspend () -> String, forget: () -> Unit, block: (token: String) -> T): T =
    try {
        block(token())
    } catch (e: HttpException) {
        if (e.code != 401) throw e
        forget()
        block(token())
    }

fun wordFromJson(o: JSONObject) =
    Word(o.getString("id"), o.text("thai") ?: "", o.text("romanization") ?: "", o.text("english") ?: "", o.noteText())

/** The words whose Thai text, romanization or English contains [text]. Spaces around [text] and the letter case are ignored. */
fun search(words: List<Word>, text: String): List<Word> {
    val t = text.trim()
    if (t.isEmpty()) return words
    return words.filter { w -> listOf(w.thai, w.romanization, w.english, w.note).any { it.contains(t, ignoreCase = true) } }
}

/** Number of rows in one request. The REST API returns at most 1000 rows for one request. */
const val PAGE = 1000

/** The table of the pronunciation list. A row with removed_at is not in the list; its scores stay. */
const val LIST = "pronunciation_items"

/** Query for one page of the item ids of the pronunciation list. With [phrasesOnly], phrases only. */
fun itemQuery(offset: Int, phrasesOnly: Boolean = false): String =
    "select=id&removed_at=is.null&order=id&limit=$PAGE&offset=$offset" + (if (phrasesOnly) "&entry_type=eq.phrase" else "")

/** The Thai letters, marks and digits of [thai]: two texts with the same key are the same entry (column thai_key). */
fun thaiKey(thai: String): String = Normalizer.normalize(thai, Normalizer.Form.NFC).replace(Regex("[^ก-๎๐-๙0-9]|ฯ"), "")

/** The columns that change when the user edits [old] to [new]. A new Thai text needs a new model recording and word split. */
fun editFields(old: Word, new: Word): JSONObject {
    val o = JSONObject().put("romanization", new.romanization).put("english", new.english).put("note", new.note)
    if (new.thai != old.thai) {
        o.put("thai", new.thai).put("entry_type", "phrase")
        listOf("native_audio_path", "native_audio_source", "word_split", "native_word_times").forEach { o.put(it, JSONObject.NULL) }
    }
    return o
}

/** Query for one page of the scored attempts of all items, with the columns that [agreementPercent] needs. */
fun scoredAttemptsQuery(offset: Int): String =
    "select=id,item_id,created_at,self_score,elevenlabs_match,paxa_match&self_score=not.is.null" +
        "&order=created_at.desc,id&limit=$PAGE&offset=$offset"

/**
 * Server client of the practice app: tables and Storage through [SupabaseApi], and the Edge
 * Function "practice" (supabase/functions/practice/index.ts). The login is in [Login].
 * All calls run on Dispatchers.IO. A failed call throws [ServerError] (answer with an error
 * status), [Login.NotLoggedIn], or IOException (no connection).
 */
class PracticeApi private constructor(context: Context) : AttemptApi {
    private val login = Login.get(context)
    private val prefs = context.getSharedPreferences("practice", Context.MODE_PRIVATE)
    private val cacheDir = context.cacheDir

    class ServerError(val code: Int, message: String) : Exception(message)

    /** Returns an error message, or null after a successful login. */
    suspend fun signIn(email: String, password: String): String? = login.signIn(email, password)

    fun signOut() = login.signOut()

    val loggedIn: Boolean get() = login.config.state.value.connected

    /** The email address of the last login. */
    val email: String get() = login.config.state.value.email

    // --- Settings ---

    /** The switch "Phrases only": the item list has only the items with the entry type "phrase". */
    var phrasesOnly: Boolean
        get() = prefs.getBoolean("phrases_only", false)
        set(v) = prefs.edit().putBoolean("phrases_only", v).apply()

    /** The speed of the Thai recording in percent, one of [THAI_SPEEDS]. */
    var thaiSpeed: Int
        get() = prefs.getInt("thai_speed", 100).takeIf { it in THAI_SPEEDS } ?: 100
        set(v) = prefs.edit().putInt("thai_speed", v).apply()

    /** The service that is switched off: [ELEVENLABS], [PAXA], or null when both services run. */
    var serviceOff: String?
        get() = prefs.getString("service_off", null)?.takeIf { it == ELEVENLABS || it == PAXA }
        set(v) = prefs.edit().putString("service_off", v?.takeIf { it == ELEVENLABS || it == PAXA }).apply()

    // --- Items and statistics ---

    /** Ids of the items of the pronunciation list; with [phrasesOnly], phrases only. */
    suspend fun itemIds(phrasesOnly: Boolean): List<String> = call { api, token ->
        pages { offset -> api.select(token, LIST, itemQuery(offset, phrasesOnly)) }.map { it.getString("id") }
    }

    // --- Pronunciation list ---

    /** The items of the pronunciation list, the last added item first. */
    suspend fun listWords(): List<Word> = call { api, token ->
        pages { offset ->
            api.select(
                token, LIST,
                "select=id,thai,romanization,english,note&removed_at=is.null&order=added_at.desc,id&limit=$PAGE&offset=$offset",
            )
        }.map(::wordFromJson)
    }

    /** The words of the vocabulary that the user can copy into the list, the newest first. */
    suspend fun vocabulary(): List<Word> = call { api, token ->
        pages { offset ->
            api.select(
                token, "vocab_active",
                "select=id,thai,romanization,english&thai=not.is.null&duplicate_of=is.null" +
                    "&order=captured_at.desc,id&limit=$PAGE&offset=$offset",
            )
        }.map(::wordFromJson)
    }

    /**
     * Adds a typed text (Thai, English or a romanization) to the list. The server fills in
     * the Thai text, the romanization and the meaning. Returns the entry; for a text that is
     * in the list already, the existing entry.
     */
    suspend fun addText(text: String): Word = add(JSONObject().put("text", text))

    /** Copies a word of the vocabulary into the list. */
    suspend fun addFromVocabulary(vocabId: String): Word = add(JSONObject().put("vocab_item_id", vocabId))

    private suspend fun add(body: JSONObject): Word = call { api, token ->
        wordFromJson(api.function(token, "practice", body.put("action", "add")))
    }

    /** Takes an entry out of the list ([on] false) or puts it back. Its scores stay. */
    suspend fun setInList(itemId: String, on: Boolean): Unit = call { api, token ->
        val at = if (on) JSONObject.NULL else Instant.now().toString()
        api.update(token, LIST, "id=eq.$itemId", JSONObject().put("removed_at", at))
    }

    /** Saves the user's changes of an entry. */
    suspend fun edit(old: Word, new: Word) {
        try {
            call { api, token -> api.update(token, LIST, "id=eq.${old.id}", editFields(old, new)) }
        } catch (e: ServerError) {
            throw if (e.code == 409) ServerError(409, "This Thai text is in the list already, or you removed it earlier. Add it with the search field.") else e
        }
    }

    /** The statistics that [pickNext] needs, by item id. Items without a scored attempt are not in the map. */
    suspend fun stats(): Map<String, ItemStats> = call { api, token ->
        statsFromJson(JSONArray(statPages(api, token)))
    }

    /** All items with a scored attempt, the last practised item first. */
    suspend fun statRows(): List<StatRow> = call { api, token ->
        val stats = statPages(api, token)
        // The ids go into the query string, so the items are read in groups of 100.
        val items = stats.map { it.getString("item_id") }.chunked(100).flatMap { ids ->
            val rows = api.select(token, LIST, "select=id,thai,romanization,english&id=in.(${ids.joinToString(",")})")
            List(rows.length()) { rows.getJSONObject(it) }
        }
        statRowsFromJson(JSONArray(stats), JSONArray(items))
    }

    private fun statPages(api: SupabaseApi, token: String): List<JSONObject> = pages { offset ->
        api.select(token, "practice_stats", "select=*&order=last_attempt_at.desc,item_id&limit=$PAGE&offset=$offset")
    }

    /** Reads page after page until a page has fewer than [PAGE] rows. */
    private fun pages(read: (offset: Int) -> JSONArray): List<JSONObject> {
        val all = mutableListOf<JSONObject>()
        while (true) {
            val rows = read(all.size)
            for (i in 0 until rows.length()) all += rows.getJSONObject(i)
            if (rows.length() < PAGE) return all
        }
    }

    /**
     * Asks the server for the model recording, the word split and the model word times of
     * an item (each is made once) and returns the item. Can take more than a minute.
     */
    suspend fun prepare(itemId: String): Item = call { api, token ->
        itemFromJson(api.function(token, "practice", JSONObject().put("action", "prepare").put("item_id", itemId)))
    }

    /** The model recording as a file in the cache folder. An existing file is used again. */
    suspend fun modelClip(item: Item): File = call { api, token ->
        val path = item.modelPath ?: throw IOException("The item has no model recording")
        cached(File(cacheDir, "model/${modelFileName(item.id, path)}")) { api.downloadFile(token, BUCKET, path) }
    }

    // --- Attempts ---

    /**
     * Uploads the clip and writes the row of the attempt [id]. The caller makes [id] once
     * for each recording. A second call with the same [id] (after a failed call) replaces
     * the clip at the same path and writes the same row: `uploadFile` sends "x-upsert", and
     * the row is an upsert. So a failed call leaves no clip under another path.
     */
    override suspend fun saveAttempt(id: String, itemId: String, wav: File): Unit = call { api, token ->
        val userId = login.config.state.value.userId ?: throw Login.NotLoggedIn()
        val path = attemptPath(userId, id)
        api.uploadFile(token, BUCKET, path, wav, "audio/wav")
        // user_id has a database default (the caller's id).
        api.upsert(token, "practice_attempts", JSONObject().put("id", id).put("item_id", itemId).put("audio_path", path))
    }

    /**
     * Asks the server to transcribe and compare an attempt; returns the row with the results.
     * The service in [serviceOff] is left out. Can take more than a minute.
     */
    override suspend fun process(attemptId: String): Attempt = call { api, token ->
        val body = JSONObject().put("action", "attempt").put("attempt_id", attemptId)
        serviceOff?.let { body.put("skip", it) }
        attemptFromJson(api.function(token, "practice", body))
    }

    /** Saves the user's score (1 to 5) of an attempt. */
    override suspend fun setScore(attemptId: String, score: Int) {
        require(score in 1..5) { "score must be 1 to 5" }
        // An update (HTTP PATCH), not an upsert: an upsert of {id, self_score} is an INSERT
        // first, and that INSERT fails the NOT NULL rule of item_id before the merge.
        call { api, token -> api.update(token, "practice_attempts", "id=eq.$attemptId", JSONObject().put("self_score", score)) }
    }

    /** The attempts of an item, newest first. */
    suspend fun attempts(itemId: String): List<Attempt> = call { api, token ->
        pages { offset ->
            api.select(token, "practice_attempts", "select=$ATTEMPT_COLUMNS&item_id=eq.$itemId&order=created_at.desc,id&limit=$PAGE&offset=$offset")
        }.map(::attemptFromJson)
    }

    /**
     * The scored attempts of all items, newest first. Each attempt has the id, the item id,
     * the date, the score and the two match marks only; all other fields are null.
     */
    suspend fun scoredAttempts(): List<Attempt> = call { api, token ->
        pages { offset -> api.select(token, "practice_attempts", scoredAttemptsQuery(offset)) }.map(::attemptFromJson)
    }

    /** The clip of an attempt as a file in the cache folder. An existing file is used again. */
    suspend fun attemptClip(a: Attempt): File = call { api, token ->
        val path = a.audioPath ?: throw IOException("The clip of this attempt was deleted")
        cached(attemptFile(a.id)) { api.downloadFile(token, BUCKET, path) }
    }

    /** Deletes the clip (in Storage and in the cache folder) and the row of an attempt. */
    suspend fun deleteAttempt(a: Attempt) = call { api, token ->
        a.audioPath?.let { path ->
            try {
                api.deleteFile(token, BUCKET, path)
            } catch (e: HttpException) {
                // Storage answers 400 or 404 for a file that does not exist: the row is still deleted.
                if (e.code != 400 && e.code != 404) throw e
            }
        }
        api.delete(token, "practice_attempts", "id=eq.${a.id}")
        attemptFile(a.id).delete()
        Unit
    }

    /** Deletes an attempt that [saveAttempt] made, by its id: the clip and the row. */
    override suspend fun deleteAttempt(attemptId: String) {
        val userId = login.config.state.value.userId ?: throw Login.NotLoggedIn()
        deleteAttempt(Attempt(attemptId, "", "", null, attemptPath(userId, attemptId), NO_RESULT, NO_RESULT, null, null))
    }

    /**
     * Asks the server to delete the user's attempt clips older than 30 days, at most once on
     * each calendar day. A failure is ignored; the next start of the app tries again.
     */
    suspend fun cleanupOncePerDay() {
        val today = LocalDate.now().toString()
        if (prefs.getString("cleanup_date", null) == today) return
        try {
            call { api, token -> api.function(token, "practice", JSONObject().put("action", "cleanup")) }
            prefs.edit().putString("cleanup_date", today).apply()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Not saved: the next call tries again.
        }
    }

    // --- Helpers ---

    private fun attemptFile(attemptId: String) = File(cacheDir, "attempts/$attemptId.wav")

    /** Returns [file] when it exists; otherwise writes the bytes of [download] to it. */
    private fun cached(file: File, download: () -> ByteArray): File {
        if (file.length() > 0) return file
        file.parentFile?.mkdirs()
        // Written under another name first, so a stopped download leaves no half file under the final name.
        val part = File(file.path + ".part")
        part.writeBytes(download())
        if (!part.renameTo(file)) { part.delete(); throw IOException("Cannot write ${file.name}") }
        return file
    }

    /**
     * Runs [block] on Dispatchers.IO with the API client and a valid access token.
     * After the status 401, [block] runs one more time with a new access token.
     * An answer with an error status becomes a [ServerError] with the server's message.
     */
    private suspend fun <T> call(block: (api: SupabaseApi, token: String) -> T): T = withContext(Dispatchers.IO) {
        try {
            withNewTokenAfter401(login::token, login::forget) { token -> block(login.api, token) }
        } catch (e: HttpException) {
            if (e.code == 401) login.forget() // the next call gets a new access token
            throw ServerError(e.code, errorText(e.code, e.body))
        }
    }

    companion object {
        const val ELEVENLABS = "elevenlabs"
        const val PAXA = "paxa"
        private const val BUCKET = "vocab-audio"
        private val NO_RESULT = Heard(null, null, null)
        private const val ATTEMPT_COLUMNS = "id,item_id,created_at,self_score,audio_path,elevenlabs_text,elevenlabs_match," +
            "elevenlabs_error,paxa_text,paxa_match,paxa_error,explanation,word_times"

        @Volatile private var instance: PracticeApi? = null
        fun get(context: Context): PracticeApi =
            instance ?: synchronized(this) { instance ?: PracticeApi(context.applicationContext).also { instance = it } }
    }
}
