package app.thaivocab.practice.ui

import app.thaivocab.practice.Attempt
import app.thaivocab.practice.PracticeApi
import app.thaivocab.practice.StatRow
import app.thaivocab.practice.agreementPercent
import app.thaivocab.practice.audio.Player
import app.thaivocab.practice.audio.decode
import app.thaivocab.practice.weakestFirst
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The server calls and the playback of the statistics screen.
 * [change] replaces the [Screen.Stats] value of the view model; it does nothing while
 * another screen is open. Call all functions on the main thread.
 */
class StatsWork(
    private val api: PracticeApi,
    private val scope: CoroutineScope,
    private val player: Player,
    /** Runs after the server deleted the attempt with this id. */
    private val onDeleted: (attemptId: String) -> Unit,
    /** Runs after the server saved this score for the attempt with this id. */
    private val onScored: (attemptId: String, score: Int) -> Unit,
    private val change: ((Screen.Stats) -> Screen.Stats) -> Unit,
) {
    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var clipJob: Job? = null

    /** Loads the item list and the two summary lines. */
    fun load() {
        listJob?.cancel()
        change { it.copy(error = null) }
        listJob = scope.launch {
            try {
                val rows = weakestFirst(api.statRows())
                val scored = api.scoredAttempts()
                change { s ->
                    s.copy(
                        rows = rows,
                        elevenlabsAgree = agreementPercent(scored) { it.elevenlabs },
                        paxaAgree = agreementPercent(scored) { it.paxa },
                        // The open item gets its new numbers; it stays open when it has left the list.
                        detail = s.detail?.let { d -> d.copy(row = rows.firstOrNull { it.itemId == d.row.itemId } ?: d.row) },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                change { it.copy(error = errorMessage(e)) }
            }
        }
    }

    fun openItem(row: StatRow) {
        change { it.copy(detail = Detail(row)) }
        loadAttempts(row.itemId)
    }

    /** Loads the attempts of the open item. */
    fun loadAttempts(itemId: String) {
        detailJob?.cancel()
        changeDetail { it.copy(error = null) }
        detailJob = scope.launch {
            try {
                val attempts = api.attempts(itemId)
                changeDetail { if (it.row.itemId == itemId) it.copy(attempts = attempts) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeDetail { it.copy(error = errorMessage(e)) }
            }
        }
    }

    fun closeItem() {
        stop()
        detailJob?.cancel()
        change { it.copy(detail = null) }
    }

    /** Plays the clip of [attempt]. A tap on the attempt that plays now stops the sound. */
    fun play(attempt: Attempt, playingId: String?) {
        stop()
        if (attempt.audioPath == null || playingId == attempt.id) return
        changeDetail { it.copy(playingId = attempt.id, error = null) }
        clipJob = scope.launch {
            try {
                val file = api.attemptClip(attempt)
                val clip = withContext(Dispatchers.Default) { decode(file) }
                player.play(clip) { changeDetail { it.copy(playingId = null) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeDetail { it.copy(playingId = null, error = errorMessage(e)) }
            }
        }
    }

    /** Deletes [attempt] on the server, then loads the numbers of the list again. */
    fun delete(attempt: Attempt) {
        stop()
        scope.launch {
            try {
                api.deleteAttempt(attempt)
                changeDetail { d -> d.copy(attempts = d.attempts?.filter { it.id != attempt.id }) }
                onDeleted(attempt.id)
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeDetail { it.copy(error = errorMessage(e)) }
            }
        }
    }

    /** Writes [value] as the score of [attempt] on the server, then loads the numbers of the list again. */
    fun setScore(attempt: Attempt, value: Int) {
        if (value !in 1..5 || value == attempt.score) return
        scope.launch {
            try {
                api.setScore(attempt.id, value)
                changeDetail { d ->
                    d.copy(attempts = d.attempts?.map { if (it.id == attempt.id) it.copy(score = value) else it }, error = null)
                }
                onScored(attempt.id, value)
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeDetail { it.copy(error = errorMessage(e)) }
            }
        }
    }

    /** Shows [message] on the list of attempts: the audio output did not play the clip. */
    fun playbackFailed(message: String) = changeDetail { it.copy(playingId = null, error = message) }

    /** Stops the sound and a clip download. */
    fun stop() {
        clipJob?.cancel()
        player.stop()
        changeDetail { it.copy(playingId = null) }
    }

    /** Stops all calls of the statistics screen. */
    fun close() {
        stop()
        listJob?.cancel()
        detailJob?.cancel()
    }

    private fun changeDetail(f: (Detail) -> Detail) = change { s -> s.copy(detail = s.detail?.let(f)) }
}
