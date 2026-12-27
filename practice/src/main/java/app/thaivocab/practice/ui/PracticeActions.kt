package app.thaivocab.practice.ui

import app.thaivocab.core.sync.LabelOption
import app.thaivocab.core.update.Updater
import app.thaivocab.practice.Attempt
import app.thaivocab.practice.Heard
import app.thaivocab.practice.Item
import app.thaivocab.practice.StatRow
import app.thaivocab.practice.Word
import app.thaivocab.practice.audio.Mode
import app.thaivocab.practice.audio.Segment
import app.thaivocab.practice.audio.WaveDrawing
import kotlinx.coroutines.flow.StateFlow

/**
 * The playhead of the sound wave drawing for the sound that plays now: the movements
 * ([segments], from `timeline`) and the value of `SystemClock.elapsedRealtime()` at the
 * start of the sound.
 */
data class Playhead(val segments: List<Segment>, val startedAt: Long)

/** The steps of one practice round. */
enum class Phase {
    /** The item is shown. The user can play the model recording and record. */
    Listen,
    /** A recording exists. The user compares the recordings and can record again. No score yet. */
    Compare,
    /** The user tapped a score. The transcriptions are shown when the server has answered. */
    Scored,
}

sealed interface Screen {
    data object Login : Screen

    /** A wait with a line of text: the item list, or the model recording of the next item. */
    data class Loading(val message: String) : Screen

    /** The label filter and the switch "Phrases only" give no item. */
    data class Empty(val message: String) : Screen

    /** The item list or the next item could not be loaded. [canNext]: an item list exists, so "Next" can pick another item. */
    data class Failed(val message: String, val canNext: Boolean) : Screen

    data class Round(
        val item: Item,
        val phase: Phase,
        val recording: Boolean = false,
        /** The playback button that plays now. */
        val playing: Mode? = null,
        /** The playhead for the sound of [playing]. The screen uses it only while [playing] has a value. */
        val playhead: Playhead? = null,
        /** The sound wave drawing: the Thai clip, and the recording of the user when one exists. */
        val waves: WaveDrawing? = null,
        /** True when "Word by word" can play: see `wordByWordAvailable`. */
        val canWordByWord: Boolean = false,
        /** The score that the user tapped; null before the phase [Phase.Scored]. */
        val score: Int? = null,
        /** True after a tap on the score in the phase [Phase.Scored]: the five score buttons are shown in its place. */
        val changeScore: Boolean = false,
        /** The row from the server after `process`. The screen reads it through [resultView] only. */
        val attempt: Attempt? = null,
        /** The message of a failed save, score or `process` call. */
        val serverError: String? = null,
        /** A fault of the recording or of the playback, for example a recording that was too short. */
        val note: String? = null,
    ) : Screen

    /**
     * The statistics screen. [rows] is null while the list loads. [elevenlabsAgree] and
     * [paxaAgree] are percent values; null = no usable attempt. [detail] is the open item.
     */
    data class Stats(
        val rows: List<StatRow>? = null,
        val elevenlabsAgree: Int? = null,
        val paxaAgree: Int? = null,
        val error: String? = null,
        val detail: Detail? = null,
    ) : Screen

    /**
     * The screen of the pronunciation list. [vocabulary] has the words that the user can add.
     * Both lists are null while they load.
     */
    data class MyList(
        val words: List<Word>? = null,
        val vocabulary: List<Word>? = null,
        val error: String? = null,
    ) : Screen
}

/** The attempts of one item on the statistics screen. [attempts] is null while the list loads. */
data class Detail(
    val row: StatRow,
    val attempts: List<Attempt>? = null,
    /** Id of the attempt whose clip loads or plays now. */
    val playingId: String? = null,
    val error: String? = null,
)

/** The text of [Screen.Empty] for an item list without items. It names the filters that are on. */
fun emptyMessage(labels: Boolean, phrasesOnly: Boolean, listOnly: Boolean = false): String = when {
    listOnly && (labels || phrasesOnly) -> "No items of your pronunciation list fit the filter. Select \"All items\" and switch off \"Phrases only\"."
    listOnly -> "Your pronunciation list is empty. Tap \"Edit list\" to add words, or practise with \"All vocabulary\" and add words there."
    phrasesOnly && labels -> "No phrases with these labels. Select other labels, or switch off \"Phrases only\"."
    phrasesOnly -> "No phrases with Thai text. Switch off \"Phrases only\", or add phrases in the recorder app."
    labels -> "No items for the selected labels. Select other labels."
    else -> "No items with Thai text. Add words in the recorder app."
}

/** One service on the result card: the text with its match mark, or the error text. */
data class HeardLine(val service: String, val text: String?, val match: Boolean?, val error: String?)

/** What the practice screen shows of the server's answer. */
sealed interface ResultView {
    /** No score yet: nothing from the server is shown. */
    data object Hidden : ResultView
    /** Scored; the server has not answered yet. */
    data object Waiting : ResultView
    /** Scored; the save or the `process` call failed, so no transcription exists. */
    data class Failed(val message: String) : ResultView
    /** Scored; the server answered. [error]: a later call failed (for example the save of the score). */
    data class Shown(val lines: List<HeardLine>, val explanation: String?, val error: String?) : ResultView
}

/**
 * The only path from the server's answer to the screen.
 * Before the user taps a score, the result is [ResultView.Hidden] in every case, also when
 * [Screen.Round.attempt] already has the transcriptions. The score stays independent of the
 * two services in this way.
 */
fun resultView(round: Screen.Round): ResultView {
    if (round.phase != Phase.Scored || round.score == null) return ResultView.Hidden
    val a = round.attempt
    return when {
        a != null -> ResultView.Shown(
            lines = listOfNotNull(heardLine("ElevenLabs", a.elevenlabs), heardLine("Paxa", a.paxa)),
            explanation = a.explanation?.takeIf { it.isNotBlank() },
            error = round.serverError,
        )
        round.serverError != null -> ResultView.Failed(round.serverError)
        else -> ResultView.Waiting
    }
}

/** The match mark of one service in an attempt row of the statistics screen. [match] null: the service failed. */
data class RowMark(val service: String, val match: Boolean?)

/**
 * The only path from an attempt to the marks in its row on the statistics screen.
 * An attempt without a score gives no marks, also when the server has the results: the
 * list has the attempt of the round in progress too, and its results stay hidden before the score.
 */
fun rowMarks(a: Attempt): List<RowMark> {
    if (a.score == null) return emptyList()
    return listOf("ElevenLabs" to a.elevenlabs, "Paxa" to a.paxa)
        .filter { (_, h) -> h.match != null || h.error != null }
        .map { (service, h) -> RowMark(service, h.match) }
}

/** Null for a service without text, match mark and error: that service was switched off for the attempt. */
private fun heardLine(service: String, h: Heard): HeardLine? =
    if (h.text == null && h.match == null && h.error == null) null else HeardLine(service, h.text, h.match, h.error)

/** What the screens read and call. PracticeViewModel implements it; the screenshot tests use sample data. */
interface PracticeActions {
    val screen: StateFlow<Screen>
    val labels: StateFlow<List<LabelOption>>
    val selected: StateFlow<Set<String>>
    /** The switch "Phrases only": the item list has only phrases, no single words. */
    val phrasesOnly: StateFlow<Boolean>
    /** True: the rounds use the pronunciation list. False: they use the whole vocabulary. */
    val listOnly: StateFlow<Boolean>
    /** Ids of the items of the pronunciation list. */
    val listIds: StateFlow<Set<String>>
    /** The service that is switched off: `PracticeApi.ELEVENLABS`, `PracticeApi.PAXA`, or null. */
    val serviceOff: StateFlow<String?>
    /** Loudness values (0..1) of the current recording, the newest last. */
    val levels: StateFlow<List<Float>>
    val update: StateFlow<Updater.Available?>
    val updateProgress: StateFlow<Float?>
    val email: String
    /** True while an attempt of an earlier round has a score and its save or its score write failed. */
    val earlierFailed: StateFlow<Boolean>

    fun signIn(email: String, password: String, onError: (String) -> Unit)
    fun signOut()
    /** Saves the label filter and loads the item list again. Empty = all items. */
    fun setLabels(values: Set<String>)
    /** Saves the switch "Phrases only" and loads the item list again, as [setLabels] does. */
    fun setPhrasesOnly(on: Boolean)
    /** Selects the pronunciation list or the whole vocabulary, and loads the item list again. */
    fun setListOnly(on: Boolean)
    /** Adds an item to the pronunciation list, or removes it. The word in the vocabulary and the scores do not change. */
    fun setInList(itemId: String, on: Boolean)
    fun openList()
    fun closeList()
    /** Closes the screen of the pronunciation list and starts a round with this item. */
    fun practise(itemId: String)
    fun setServiceOff(service: String?)

    /** Plays what the button of [mode] plays. A tap on the button that plays now stops the sound. */
    fun play(mode: Mode)
    fun recordStart()
    fun recordStop()
    /** The first score of a round, or, after [changeScore], the new score. */
    fun score(value: Int)
    /** Shows the five score buttons in place of the tapped score of the round. */
    fun changeScore()
    /** Runs the failed step again: the item list, the item, or the save and `process` calls. */
    fun retry()
    fun again()
    fun next()
    /** Runs the failed calls of the attempts of earlier rounds again. */
    fun retryEarlier()
    /** Deletes the attempts of earlier rounds whose calls failed: on the server and the local files. */
    fun discardEarlier()

    fun openStats()
    fun closeStats()
    fun openItem(row: StatRow)
    fun closeItem()
    fun playAttempt(attempt: Attempt)
    fun deleteAttempt(attempt: Attempt)
    /** Writes [value] as the score of an attempt of the statistics screen. */
    fun setAttemptScore(attempt: Attempt, value: Int)

    fun installUpdate()
}
