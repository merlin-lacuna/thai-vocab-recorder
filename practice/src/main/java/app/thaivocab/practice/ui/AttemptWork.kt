package app.thaivocab.practice.ui

import app.thaivocab.practice.Attempt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.net.ssl.SSLException

/** The text that the screens show for a failed call. */
fun errorMessage(e: Throwable): String = when (e) {
    is UnknownHostException, is SocketException, is SocketTimeoutException, is SSLException ->
        "No connection to the server."
    else -> e.message?.takeIf { it.isNotBlank() } ?: e.toString()
}

/** The server calls that [AttemptWork] makes. PracticeApi implements them; the unit tests use a copy in memory. */
interface AttemptApi {
    /**
     * Uploads the clip and writes the row of the attempt [id]. A second call with the same
     * [id] writes the same clip path and the same row again.
     */
    suspend fun saveAttempt(id: String, itemId: String, wav: File)
    /** Asks the server to transcribe and compare an attempt; returns the row with the results. */
    suspend fun process(attemptId: String): Attempt
    suspend fun setScore(attemptId: String, score: Int)
    /** Deletes the clip and the row. An attempt that does not exist is not an error. */
    suspend fun deleteAttempt(attemptId: String)
}

/**
 * The server calls for the recordings of one practice round.
 *
 * The functions [newRecording], [setScore], [retry] and [discard] only write down what
 * the user wants, and start a run. A run holds [lock], so two runs never make calls at the
 * same time, and no run is cancelled. Before each call, a run reads what the user wants at
 * that moment:
 * 1. delete the attempts of all recordings that are not the last recording (after
 *    [discard]: of all recordings),
 * 2. save the last recording as an attempt,
 * 3. save the score, when the saved score is not the tapped score.
 * The transcription call (`process`) starts after step 2 and runs outside [lock], so a new
 * recording does not wait for it. Its answer is dropped when it is not for the last recording.
 *
 * Call all functions on the main thread. [onChange] runs on the main thread after
 * [result], [error] or [settled] changed.
 */
class AttemptWork(
    private val api: AttemptApi,
    private val scope: CoroutineScope,
    private val itemId: String,
    /** Makes the id of an attempt, once for each recording. A repeated save uses the same id. */
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val onChange: (AttemptWork) -> Unit,
) {
    private class Recording(val id: String, val file: File) {
        /** True from the start of the first save call: the clip or the row can exist on the server. */
        var sent = false
        var saved = false
        var savedScore: Int? = null
        var processRuns = false
    }

    /** The row from the server with the transcriptions of the last recording. */
    var result: Attempt? = null
        private set

    /** The message of a failed delete, save or score call; null while none has failed. */
    var saveError: String? = null
        private set

    /** The message of a failed `process` call. */
    var processError: String? = null
        private set

    /** The message of the failed call; null while no call has failed. */
    val error: String? get() = saveError ?: processError

    var score: Int? = null
        private set

    /** Id of the attempt of the last recording; null before the first recording and after [discard]. */
    val attemptId: String? get() = last?.id

    /**
     * True when no call is left: the last recording and the tapped score are on the server,
     * or, after [discard], no attempt and no file of this round exists any more.
     */
    val settled: Boolean
        get() = if (discarded) old.isEmpty()
        else old.isEmpty() && last.let { it != null && it.saved && score != null && it.savedScore == score }

    private var last: Recording? = null
    /** Recordings that are not the last one. Step 1 deletes their attempts and files. */
    private val old = mutableListOf<Recording>()
    private var discarded = false
    /** Goes up with each call of a public function. A run compares it to see a new wish of the user. */
    private var version = 0
    private val lock = Mutex()
    private val jobs = mutableListOf<Job>()

    /** A new recording replaces the recording before it. The attempt of that recording is deleted before the save. */
    fun newRecording(wav: File) {
        if (discarded) { wav.delete(); return }
        last?.let { old += it }
        last = Recording(newId(), wav)
        result = null
        saveError = null
        processError = null
        start()
    }

    /** Saves [value] as the score of the last recording. A second call replaces the first score. */
    fun setScore(value: Int) {
        score = value
        start()
    }

    /** For a score that another part of the app has written to the attempt on the server. */
    fun scoreWritten(value: Int) {
        score = value
        val rec = last
        // Without a saved attempt in this object, a run writes the score again after the save.
        if (rec != null && rec.saved) rec.savedScore = value else start()
    }

    /** Runs the failed calls again. */
    fun retry() {
        if (last == null && old.isEmpty()) return
        saveError = null
        processError = null
        onChange(this)
        start()
    }

    /**
     * For a round that ends without a score, or an attempt that the user does not want:
     * deletes the attempts of all recordings of the round on the server, and the files.
     * Returns the job of the run.
     */
    fun discard(): Job {
        discarded = true
        last?.let { old += it }
        last = null
        result = null
        saveError = null
        processError = null
        return start()
    }

    /** Waits until all runs and `process` calls of this object have ended. */
    suspend fun join() {
        while (true) {
            val active = jobs.filter { it.isActive }
            if (active.isEmpty()) return
            active.joinAll()
        }
    }

    private fun start(): Job {
        version++
        return launchJob { lock.withLock { run() } }
    }

    private fun launchJob(block: suspend () -> Unit): Job {
        jobs.removeAll { !it.isActive }
        return scope.launch { block() }.also { jobs += it }
    }

    /** Makes calls until nothing is left to do, or until a call fails. */
    private suspend fun run() {
        while (true) {
            val seen = version
            try {
                if (!step()) {
                    // All calls of this run had success: an error of a run before it is not true any more.
                    saveError = null
                    break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The user changed the wish during the failed call (for example with a new
                // recording): the next step reads the new wish.
                if (seen != version) continue
                saveError = errorMessage(e)
                break
            }
        }
        onChange(this)
    }

    /** Makes the first call that is needed now. Returns false when no call is needed. */
    private suspend fun step(): Boolean {
        val stale = old.firstOrNull()
        if (stale != null) {
            if (stale.sent) api.deleteAttempt(stale.id)
            stale.file.delete()
            old -= stale
            return true
        }
        val rec = last ?: return false
        if (!rec.saved) {
            rec.sent = true
            api.saveAttempt(rec.id, itemId, rec.file)
            rec.saved = true
            // After a new recording or a discard during the upload, `rec` is in `old` now and step 1 deletes it.
            if (rec === last) {
                rec.file.delete()
                startProcess(rec)
            }
            return true
        }
        val wanted = score
        if (wanted != null && rec.savedScore != wanted) {
            api.setScore(rec.id, wanted)
            rec.savedScore = wanted
            return true
        }
        // [retry] removes the error of a failed `process` call, and the call starts again here.
        if (result == null && processError == null) startProcess(rec)
        return false
    }

    /** Starts the `process` call for [rec] without [lock]. The answer is used only while [rec] is the last recording. */
    private fun startProcess(rec: Recording) {
        if (rec.processRuns) return
        rec.processRuns = true
        launchJob {
            try {
                val row = api.process(rec.id)
                if (rec === last) { result = row; processError = null; onChange(this) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (rec === last) { processError = errorMessage(e); onChange(this) }
            } finally {
                rec.processRuns = false
            }
        }
    }
}
