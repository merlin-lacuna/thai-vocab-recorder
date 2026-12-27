package app.thaivocab.practice.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.thaivocab.core.audio.WavRecorder
import app.thaivocab.core.update.Updater
import app.thaivocab.practice.Attempt
import app.thaivocab.practice.Item
import app.thaivocab.practice.ItemStats
import app.thaivocab.practice.PracticeApi
import app.thaivocab.practice.StatRow
import app.thaivocab.practice.Word
import app.thaivocab.practice.audio.Clip
import app.thaivocab.practice.audio.Mode
import app.thaivocab.practice.audio.Player
import app.thaivocab.practice.audio.decode
import app.thaivocab.practice.audio.parts
import app.thaivocab.practice.audio.timeline
import app.thaivocab.practice.audio.waveDrawing
import app.thaivocab.practice.audio.nextThaiSpeed
import app.thaivocab.practice.audio.overlay
import app.thaivocab.practice.audio.wordByWordAvailable
import app.thaivocab.practice.pickNext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

class PracticeViewModel(app: Application) : AndroidViewModel(app), PracticeActions {
    private val api = PracticeApi.get(app)
    private val player = Player(onError = ::onPlaybackError)
    private val recorder = WavRecorder()
    private val updater = Updater(app)

    private val _screen = MutableStateFlow<Screen>(if (api.loggedIn) Screen.Loading(LOADING_ITEMS) else Screen.Login)
    override val screen: StateFlow<Screen> = _screen.asStateFlow()
    private val _phrasesOnly = MutableStateFlow(api.phrasesOnly)
    override val phrasesOnly: StateFlow<Boolean> = _phrasesOnly.asStateFlow()
    private val _listIds = MutableStateFlow<Set<String>>(emptySet())
    override val listIds: StateFlow<Set<String>> = _listIds.asStateFlow()
    private val _thaiSpeed = MutableStateFlow(api.thaiSpeed)
    override val thaiSpeed: StateFlow<Int> = _thaiSpeed.asStateFlow()
    private val speed: Float get() = _thaiSpeed.value / 100f
    private val _serviceOff = MutableStateFlow(api.serviceOff)
    override val serviceOff: StateFlow<String?> = _serviceOff.asStateFlow()
    private val _levels = MutableStateFlow<List<Float>>(emptyList())
    override val levels: StateFlow<List<Float>> = _levels.asStateFlow()
    private val _update = MutableStateFlow<Updater.Available?>(null)
    override val update: StateFlow<Updater.Available?> = _update.asStateFlow()
    private val _updateProgress = MutableStateFlow<Float?>(null)
    override val updateProgress: StateFlow<Float?> = _updateProgress.asStateFlow()
    override val email: String get() = api.email
    private val _earlierFailed = MutableStateFlow(false)
    override val earlierFailed: StateFlow<Boolean> = _earlierFailed.asStateFlow()

    /** Ids of the items of the pronunciation list (with the switch "Phrases only": its phrases), and the statistics for [pickNext]. */
    private var ids: List<String> = emptyList()
    private var itemStats: Map<String, ItemStats> = emptyMap()
    /** The id of the item of the last round; [pickNext] leaves it out. */
    private var currentId: String? = null
    private var loadJob: Job? = null
    private var listJob: Job? = null
    /** Items whose change of the pronunciation list runs now. */
    private val listChanges = mutableSetOf<String>()
    /** True after a change of the pronunciation list : [ids] is out of date. */
    private var idsOld = false
    /** The item of the round behind the list screen, after the user edited it. */
    private var reloadOnClose: String? = null
    /** What "Try again" runs on the screen [Screen.Failed]. */
    private var retryLoad: () -> Unit = ::loadItems

    // The current round: the two decoded clips, and the server calls for the recordings.
    private var thai: Clip? = null
    private var me: Clip? = null
    private var work: AttemptWork? = null
    private var recordingFile: File? = null
    private var recordingNumber = 0
    /** The word times of the recording that the sound wave drawing of the round was made with. */
    private var waveTimes: List<Pair<Double, Double>>? = null

    /**
     * The works of earlier rounds that have a score and whose calls have not all ended.
     * A work leaves the list when its attempt and its score are on the server, or when it
     * was discarded and nothing of it is left.
     */
    private val earlier = mutableListOf<AttemptWork>()
    private var signOutJob: Job? = null

    /**
     * The practice screen under the statistics screen or the screen of the pronunciation list.
     * Changes of the round go here while one of these screens is open.
     */
    private var behindStats: Screen? = null
    private val statsWork = StatsWork(api, viewModelScope, player, ::onAttemptDeleted, ::onAttemptScored) { f ->
        (_screen.value as? Screen.Stats)?.let { _screen.value = f(it) }
    }

    init {
        if (api.loggedIn) onLoggedIn()
        viewModelScope.launch { _update.value = updater.check() }
    }

    private fun onLoggedIn() {
        viewModelScope.launch { api.cleanupOncePerDay() }
        loadItems()
    }

    override fun signIn(email: String, password: String, onError: (String) -> Unit) {
        viewModelScope.launch {
            val error = api.signIn(email, password)
            if (error != null) onError(error) else onLoggedIn()
        }
    }

    /**
     * The calls of the round and of earlier rounds need the access token. So the token is
     * removed after these calls have ended (for a round without a score: the delete of its
     * attempt), or after [SIGN_OUT_WAIT_MS] at the latest.
     */
    override fun signOut() {
        if (signOutJob?.isActive == true) return
        val works = earlier + listOfNotNull(work)
        leaveRound()
        earlier.clear()
        _earlierFailed.value = false
        loadJob?.cancel()
        listJob?.cancel()
        statsWork.close()
        behindStats = null
        _listIds.value = emptySet()
        _screen.value = Screen.Loading(LOGGING_OUT)
        signOutJob = viewModelScope.launch {
            withTimeoutOrNull(SIGN_OUT_WAIT_MS) { works.forEach { it.join() } }
            // The user can start a load during the wait ("Phrases only"): it ends here.
            loadJob?.cancel()
            leaveRound()
            earlier.clear()
            statsWork.close()
            behindStats = null
            api.signOut()
            _screen.value = Screen.Login
        }
    }

    /** Opens the login screen when the saved login is not valid any more. */
    private fun checkLogin() { if (!api.loggedIn && _screen.value != Screen.Login) signOut() }

    /** Ends a recording and stops the sound: the app has left the foreground. */
    fun leaveForeground() {
        recordStop()
        player.stop()
        updateRound { it.copy(playing = null) }
        if (_screen.value is Screen.Stats) statsWork.stop()
    }

    private fun onPlaybackError(message: String) {
        if (_screen.value is Screen.Stats) statsWork.playbackFailed(message)
        else updateRound { it.copy(playing = null, note = message) }
    }

    override fun setPhrasesOnly(on: Boolean) {
        if (on == _phrasesOnly.value) return
        _phrasesOnly.value = on
        api.phrasesOnly = on
        loadItems()
    }

    override fun nextThaiSpeed() {
        val next = nextThaiSpeed(_thaiSpeed.value)
        api.thaiSpeed = next
        _thaiSpeed.value = next
        player.stop()
        updateRound { it.copy(playing = null, playhead = null) }
        drawWaves()
    }

    override fun setServiceOff(service: String?) {
        api.serviceOff = service
        _serviceOff.value = api.serviceOff
    }

    // --- Item list and the start of a round ---

    /** Sets a screen of the practice part. While another screen covers it, the screen is kept for later. */
    private fun show(s: Screen) {
        if (_screen.value is Screen.Stats || _screen.value is Screen.MyList) behindStats = s else _screen.value = s
    }

    private fun updateRound(f: (Screen.Round) -> Screen.Round) {
        val s = _screen.value
        if (s is Screen.Round) _screen.value = f(s) else (behindStats as? Screen.Round)?.let { behindStats = f(it) }
    }

    private val round: Screen.Round? get() = _screen.value as? Screen.Round

    /** Ends the current round, shows [message], and runs [block]. A failure of [block] opens [Screen.Failed]. */
    private fun load(message: String, block: suspend () -> Unit) {
        leaveRound()
        loadJob?.cancel()
        show(Screen.Loading(message))
        loadJob = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show(Screen.Failed(errorMessage(e), canNext = ids.size > 1))
                checkLogin()
            }
        }
    }

    private fun loadItems() {
        retryLoad = ::loadItems
        ids = emptyList()
        idsOld = false
        load(LOADING_ITEMS) {
            val phrases = _phrasesOnly.value
            ids = api.itemIds(phrases)
            itemStats = api.stats()
            _listIds.value = api.listWords().map { it.id }.toSet()
            if (ids.isEmpty()) {
                show(Screen.Empty(emptyMessage(phrases)))
            } else {
                showItem(pickNext(ids, itemStats, currentId))
            }
        }
    }

    private fun loadItem(id: String) = load(PREPARING) { showItem(id) }

    /** Asks the server to prepare the item, loads and decodes the model recording, and opens the round. */
    private suspend fun showItem(id: String) {
        currentId = id
        retryLoad = { loadItem(id) }
        val item = api.prepare(id)
        val file = api.modelClip(item)
        thai = withContext(Dispatchers.Default) { Clip(decode(file)) }
        newRound(item)
    }

    private fun newRound(item: Item) {
        me = null
        work = AttemptWork(api, viewModelScope, item.id, onChange = ::onWorkChange)
        show(Screen.Round(item, Phase.Listen))
        drawWaves()
    }

    /**
     * Makes the sound wave drawing of the round from the clips and the word times of this
     * moment. It runs once for each change of them: a new round, a new recording, and the
     * arrival of the word times of the recording.
     */
    private fun drawWaves() {
        val thai = thai ?: return
        waveTimes = work?.result?.wordTimes
        updateRound { it.copy(waves = waveDrawing(thai, me, it.item.modelWordTimes, waveTimes, speed = speed)) }
    }

    /**
     * Stops the sound and the recorder. A round without a score: its attempt on the server
     * is deleted. A round with a score: its calls continue, and the work goes to [earlier],
     * so a failure is shown on the next screens.
     */
    private fun leaveRound() {
        cancelRecording()
        player.stop()
        work?.let { if (it.score == null) it.discard() else earlier += it }
        work = null
        me = null
        checkEarlier()
    }

    /** Removes the works that have ended from [earlier], and sets the line "An earlier attempt was not saved." */
    private fun checkEarlier() {
        earlier.removeAll { it.settled }
        // A failed `process` call alone is not shown: the attempt and its score are on the server.
        _earlierFailed.value = earlier.any { it.saveError != null }
    }

    override fun retryEarlier() {
        earlier.filter { it.saveError != null }.forEach { it.retry() }
        checkEarlier()
    }

    override fun discardEarlier() {
        earlier.filter { it.saveError != null }.forEach { it.discard() }
        checkEarlier()
    }

    override fun retry() {
        when (val s = _screen.value) {
            is Screen.Round -> work?.retry()
            is Screen.Stats -> if (s.detail != null) statsWork.loadAttempts(s.detail.row.itemId) else statsWork.load()
            is Screen.MyList -> loadList()
            is Screen.Failed, is Screen.Empty -> retryLoad()
            else -> {}
        }
    }

    override fun again() {
        val r = round ?: return
        if (r.phase != Phase.Scored) return
        // The server calls of the scored round continue; their answer does not change the new round.
        leaveRound()
        newRound(r.item)
    }

    override fun next() {
        if (ids.isEmpty() || idsOld) { loadItems(); return }
        load(PREPARING) {
            // New statistics for the choice. Without an answer from the server, the last statistics are used.
            try { itemStats = api.stats() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            showItem(pickNext(ids, itemStats, currentId))
        }
    }

    // --- Playback, recording and score ---

    override fun play(mode: Mode) {
        val r = round ?: return
        if (r.recording) return
        player.stop()
        if (r.playing == mode) { updateRound { it.copy(playing = null) }; return }
        val thai = thai ?: return
        val me = me ?: thai.takeIf { mode == Mode.THAI } ?: return
        if (mode == Mode.WORD_BY_WORD && !r.canWordByWord) return
        val meTimes = work?.result?.wordTimes
        // The playhead moves on the axis of the drawing on the screen.
        val segments = r.waves?.let { timeline(mode, it.axis, r.item.modelWordTimes, meTimes, speed = speed) } ?: emptyList()
        val playhead = Playhead(segments, SystemClock.elapsedRealtime())
        updateRound { it.copy(playing = mode, playhead = playhead, note = null) }
        val done = { updateRound { it.copy(playing = null, playhead = null) } }
        if (mode == Mode.OVERLAY) {
            val plan = overlay(thai, me, r.item.modelWordTimes, meTimes, speed)
            player.playTogether(plan.thai, speed, plan.me, plan.meSpeed * speed) { done() }
        } else {
            player.playSequence(
                parts(mode, thai, me, r.item.modelWordTimes, meTimes, speed),
                // A part can start later than calculated (the end of the part before it is
                // reported late): the playhead is set to the start of the part.
                onPart = { i ->
                    segments.firstOrNull { it.part == i }?.let { first ->
                        updateRound {
                            if (it.playhead?.segments !== segments) it
                            else it.copy(playhead = Playhead(segments, SystemClock.elapsedRealtime() - first.startMs))
                        }
                    }
                },
            ) { done() }
        }
    }

    override fun recordStart() {
        val r = round ?: return
        if (r.recording || r.phase == Phase.Scored) return
        if (getApplication<Application>().checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            updateRound { it.copy(note = NO_PERMISSION) }
            return
        }
        player.stop()
        val file = File(getApplication<Application>().cacheDir, "recordings/attempt-${++recordingNumber}.wav")
        _levels.value = emptyList()
        try {
            // The recorder calls this function on its own thread.
            recorder.start(file) { level -> _levels.update { (it + level).takeLast(MAX_LEVELS) } }
        } catch (e: Exception) {
            recorder.stop()
            updateRound { it.copy(playing = null, note = NO_MICROPHONE) }
            return
        }
        recordingFile = file
        updateRound { it.copy(recording = true, playing = null, note = null) }
    }

    override fun recordStop() {
        val file = recordingFile ?: return
        recordingFile = null
        val ms = recorder.stop()
        updateRound { it.copy(recording = false) }
        if (ms < MIN_RECORDING_MS) {
            file.delete()
            updateRound { it.copy(note = TOO_SHORT) }
            return
        }
        val w = work ?: return
        val number = recordingNumber
        viewModelScope.launch {
            // Decoded at once, so the playback buttons work before the upload ends.
            val clip = try {
                withContext(Dispatchers.Default) { Clip(decode(file)) }
            } catch (e: Exception) {
                updateRound { it.copy(note = errorMessage(e)) }
                return@launch
            }
            if (work !== w || number != recordingNumber) { file.delete(); return@launch }
            me = clip
            player.stop()
            updateRound {
                it.copy(phase = Phase.Compare, playing = null, canWordByWord = false, attempt = null, serverError = null)
            }
            w.newRecording(file)
            drawWaves()
        }
    }

    /** Stops the recorder and deletes the file, for a recording that the user did not end with a release. */
    private fun cancelRecording() {
        recorder.stop()
        recordingFile?.delete()
        recordingFile = null
        updateRound { it.copy(recording = false) }
    }

    override fun score(value: Int) {
        val r = round ?: return
        if (r.recording || value !in 1..5) return
        when {
            r.phase == Phase.Compare -> {
                updateRound { it.copy(phase = Phase.Scored, score = value) }
                work?.setScore(value)
            }
            // A tap on the number that is the score now closes the buttons without a call.
            r.phase == Phase.Scored && r.changeScore -> {
                updateRound { it.copy(score = value, changeScore = false) }
                if (value != r.score) work?.setScore(value)
            }
        }
    }

    override fun changeScore() {
        updateRound { if (it.phase == Phase.Scored) it.copy(changeScore = true) else it }
    }

    private fun onWorkChange(w: AttemptWork) {
        if (w !== work) {
            checkEarlier()
            checkLogin()
            return
        }
        updateRound {
            it.copy(
                attempt = w.result, serverError = w.error,
                canWordByWord = wordByWordAvailable(it.item.words.size, it.item.modelWordTimes, w.result?.wordTimes),
            )
        }
        if (w.result?.wordTimes != waveTimes) drawWaves()
        checkLogin()
    }

    // --- Pronunciation list ---

    /** Keeps the practice screen for later and stops its sounds. Returns false when no practice screen is open. */
    private fun cover(): Boolean {
        val s = _screen.value
        if (s is Screen.Stats || s is Screen.MyList || s is Screen.Login) return false
        cancelRecording()
        player.stop()
        updateRound { it.copy(playing = null) }
        behindStats = _screen.value
        return true
    }

    private fun updateList(f: (Screen.MyList) -> Screen.MyList) {
        (_screen.value as? Screen.MyList)?.let { _screen.value = f(it) }
    }

    override fun openList() {
        if (!cover()) return
        _screen.value = Screen.MyList()
        loadList()
    }

    private fun loadList() {
        listJob?.cancel()
        updateList { it.copy(error = null) }
        listJob = viewModelScope.launch {
            try {
                val words = api.listWords()
                _listIds.value = words.map { it.id }.toSet()
                updateList { it.copy(words = words) }
                val vocabulary = api.vocabulary()
                updateList { it.copy(vocabulary = vocabulary) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateList { it.copy(error = errorMessage(e)) }
                checkLogin()
            }
        }
    }

    override fun closeList() {
        if (_screen.value !is Screen.MyList) return
        listJob?.cancel()
        val behind = behindStats
        behindStats = null
        _screen.value = behind ?: Screen.Loading(LOADING_ITEMS)
        // The message "the list is empty" is out of date after the user added a word.
        if (idsOld && behind is Screen.Empty) loadItems()
        else reloadOnClose?.let { loadItem(it) }
        reloadOnClose = null
    }

    override fun practise(itemId: String) {
        if (_screen.value !is Screen.MyList) return
        listJob?.cancel()
        behindStats?.let { _screen.value = it }
        behindStats = null
        loadItem(itemId)
    }

    override fun setInList(itemId: String, on: Boolean) = changeList(itemId) {
        api.setInList(itemId, on)
        _listIds.update { if (on) it + itemId else it - itemId }
        updateList { s -> if (on) s else s.copy(words = s.words?.filter { it.id != itemId }) }
    }

    override fun addText(text: String) { if (text.isNotBlank()) add(text.trim()) { api.addText(text.trim()) } }

    override fun addFromVocabulary(word: Word) = add(word.thai) { api.addFromVocabulary(word.id) }

    private fun add(name: String, call: suspend () -> Word) = changeList(ADD) {
        updateList { it.copy(adding = name) }
        try {
            val word = call()
            _listIds.update { it + word.id }
            updateList { s -> s.copy(words = listOf(word) + s.words.orEmpty().filter { it.id != word.id }) }
        } finally {
            updateList { it.copy(adding = null) }
        }
    }

    override fun editWord(old: Word, new: Word) = changeList(old.id) {
        api.edit(old, new)
        updateList { s -> s.copy(words = s.words?.map { if (it.id == old.id) new else it }) }
        // The round behind the list still has the old text and the old recording.
        if ((behindStats as? Screen.Round)?.item?.id == old.id) reloadOnClose = old.id
    }

    /** Runs one change of the pronunciation list. A second tap for the same [key] is ignored while the first runs. */
    private fun changeList(key: String, block: suspend () -> Unit) {
        if (!listChanges.add(key)) return
        viewModelScope.launch {
            try {
                updateList { it.copy(error = null) }
                block()
                idsOld = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = "The pronunciation list did not change. ${errorMessage(e)}"
                if (_screen.value is Screen.MyList) updateList { it.copy(error = message) }
                else updateRound { it.copy(note = message) }
                checkLogin()
            } finally {
                listChanges -= key
            }
        }
    }

    // --- Statistics screen ---

    override fun openStats() {
        if (!cover()) return
        _screen.value = Screen.Stats()
        statsWork.load()
    }

    override fun closeStats() {
        if (_screen.value !is Screen.Stats) return
        statsWork.close()
        _screen.value = behindStats ?: Screen.Loading(LOADING_ITEMS)
        behindStats = null
    }

    override fun openItem(row: StatRow) = statsWork.openItem(row)
    override fun closeItem() = statsWork.closeItem()

    override fun playAttempt(attempt: Attempt) =
        statsWork.play(attempt, (_screen.value as? Screen.Stats)?.detail?.playingId)

    override fun deleteAttempt(attempt: Attempt) = statsWork.delete(attempt)

    override fun setAttemptScore(attempt: Attempt, value: Int) = statsWork.setScore(attempt, value)

    /**
     * The statistics screen deleted an attempt. When it was the attempt of the round under
     * the statistics screen, that round starts again at the phase "Listen": no attempt
     * exists that a score or a transcription can belong to.
     */
    private fun onAttemptDeleted(attemptId: String) {
        val w = work ?: return
        val r = (behindStats ?: _screen.value) as? Screen.Round ?: return
        if (w.attemptId != attemptId) return
        // Deletes the local file. The delete calls on the server find no attempt.
        w.discard()
        me = null
        work = AttemptWork(api, viewModelScope, r.item.id, onChange = ::onWorkChange)
        updateRound { Screen.Round(it.item, Phase.Listen) }
        drawWaves()
    }

    /** The statistics screen wrote a score. For the attempt of the round under it, the round gets this score. */
    private fun onAttemptScored(attemptId: String, score: Int) {
        val w = work ?: return
        if (w.attemptId != attemptId) return
        w.scoreWritten(score)
        updateRound { it.copy(phase = Phase.Scored, score = score, changeScore = false) }
    }

    // --- Update ---

    override fun installUpdate() {
        if (_updateProgress.value != null) return
        viewModelScope.launch {
            _updateProgress.value = 0f
            try {
                updater.install(updater.download { p -> _updateProgress.value = p })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The banner shows the button again; the user can tap it again.
            } finally {
                _updateProgress.value = null
            }
        }
    }

    override fun onCleared() {
        recorder.stop()
        player.release()
    }

    private companion object {
        /** The key of [changeList] for a new entry. */
        private const val ADD = "add"
        const val LOADING_ITEMS = "Loading the items…"
        const val PREPARING = "Preparing the item… The first time can take a minute."
        const val NO_PERMISSION = "The app has no permission for the microphone. Allow the microphone in the Android settings of this app."
        const val NO_MICROPHONE = "The microphone is not available."
        const val LOGGING_OUT = "Logging out…"
        /** The longest wait for the last server calls before the access token is removed. */
        const val SIGN_OUT_WAIT_MS = 5_000L
        const val TOO_SHORT = "The recording was too short. Hold the button while you speak."
        const val MIN_RECORDING_MS = 300L
        /** Number of loudness values that the display keeps: 3 seconds. */
        const val MAX_LEVELS = 60
    }
}
