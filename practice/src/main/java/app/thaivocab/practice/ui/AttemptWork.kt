package app.thaivocab.practice.ui

import app.thaivocab.practice.Attempt
import app.thaivocab.practice.PracticeApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** The text that the screens show for a failed call. */
fun errorMessage(e: Throwable): String = when (e) {
    is UnknownHostException, is SocketException, is SocketTimeoutException, is SSLException ->
        "No connection to the server."
    else -> e.message?.takeIf { it.isNotBlank() } ?: e.toString()
}

/**
 * The server calls for the recordings of one practice round, in this order:
 * 1. delete the attempts of earlier recordings of the round,
 * 2. upload the last recording as a new attempt,
 * 3. save the score, when the user has tapped one,
 * 4. ask the server for the transcriptions (`process`).
 * A step that is done is not run again, so [retry] continues at the failed step.
 * Call all functions on the main thread. [onChange] runs on the main thread after
 * [result] or [error] changed.
 */
class AttemptWork(
    private val api: PracticeApi,
    private val scope: CoroutineScope,
    private val itemId: String,
    private val onChange: (AttemptWork) -> Unit,
) {
    /** The row from the server with the transcriptions of the last recording. */
    var result: Attempt? = null
        private set

    /** The message of the failed step; null while no step has failed. */
    var error: String? = null
        private set

    var score: Int? = null
        private set

    private var file: File? = null
    private var savedId: String? = null
    private val oldIds = mutableListOf<String>()
    private var scoreSaved = false
    private var scoreCallRuns = false
    private var job: Job? = null

    /** A new recording replaces the recording before it. Its attempt on the server is deleted first. */
    fun newRecording(wav: File) {
        // Cancelled here, not in the new job: after this line the job of the recording before
        // cannot set [result] any more.
        val before = job?.also { it.cancel() }
        result = null
        error = null
        job = scope.launch {
            before?.join()
            savedId?.let { oldIds += it }
            savedId = null
            file?.takeIf { it != wav }?.delete()
            file = wav
            steps()
        }
    }

    /** Saves the score at once when the attempt exists; otherwise step 3 saves it after the upload. */
    fun setScore(value: Int) {
        score = value
        scoreSaved = false
        launchScore()
    }

    /** Runs the steps again from the failed step. While the steps run, only the save of the score runs again. */
    fun retry() {
        if (file == null) return
        error = null
        onChange(this)
        if (job?.isActive == true) launchScore() else job = scope.launch { steps() }
    }

    private fun launchScore() {
        scope.launch {
            try {
                saveScore()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /** For a round that ends without a score: stops the steps and deletes the round's attempts on the server. */
    fun discard() {
        val before = job?.also { it.cancel() }
        job = scope.launch {
            before?.join()
            savedId?.let { oldIds += it }
            savedId = null
            file?.delete()
            // A failed call leaves an attempt without a score on the server. The statistics do not count it.
            runCatching { for (id in oldIds.toList()) { api.deleteAttempt(id); oldIds -= id } }
        }
    }

    private suspend fun steps() {
        try {
            while (oldIds.isNotEmpty()) {
                api.deleteAttempt(oldIds.first())
                oldIds.removeAt(0)
            }
            if (savedId == null) {
                val wav = file ?: return
                // Not cancellable: the id of an uploaded attempt must reach this object, so that a
                // new recording can delete the attempt.
                withContext(NonCancellable) { savedId = api.saveAttempt(itemId, wav) }
                wav.delete()
            }
            saveScore()
            if (result == null) result = api.process(savedId!!)
            // A second time: the user can tap the score while `process` runs, and that save can fail.
            saveScore()
            error = null
            onChange(this)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
        }
    }

    private suspend fun saveScore() {
        val value = score ?: return
        val id = savedId ?: return
        if (scoreSaved || scoreCallRuns) return
        scoreCallRuns = true
        try {
            api.setScore(id, value)
            scoreSaved = true
        } finally {
            scoreCallRuns = false
        }
    }

    private fun fail(e: Exception) {
        error = errorMessage(e)
        onChange(this)
    }
}
