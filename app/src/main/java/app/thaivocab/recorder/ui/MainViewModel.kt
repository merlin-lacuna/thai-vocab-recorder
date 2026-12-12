package app.thaivocab.recorder.ui

import android.app.Application
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.thaivocab.core.audio.WavRecorder
import app.thaivocab.core.data.CaptureContext
import app.thaivocab.core.data.ContextSetting
import app.thaivocab.core.data.ContextCatalog
import app.thaivocab.core.data.CustomContext
import app.thaivocab.core.data.Transcription
import app.thaivocab.core.data.VocabEntry
import app.thaivocab.core.data.VocabStore
import app.thaivocab.core.sync.Connection
import app.thaivocab.core.sync.HttpException
import app.thaivocab.core.sync.SupabaseConfig
import app.thaivocab.core.sync.SyncWorker
import app.thaivocab.core.update.Updater
import app.thaivocab.recorder.sign.SignPhrase
import app.thaivocab.recorder.sign.SignReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** The two clips of a new word. */
enum class Clip { THAI, ENGLISH }

/** A word that is being recorded; [native]: the Thai clip is a native speaker's recording. */
data class Draft(val id: String, val thaiFile: String?, val englishFile: String?, val native: Boolean) {
    fun without(clip: Clip?) = when (clip) {
        Clip.THAI -> copy(thaiFile = null)
        Clip.ENGLISH -> copy(englishFile = null)
        null -> this
    }
}

/**
 * The Sign screen: the photo, the phrases that the server read on it, and the phrases that
 * the user selected (indexes in [phrases]). [photo] is null while the photo is decoded.
 * [reading]: the photo is decoded or the server has not answered yet.
 */
data class SignState(
    val photo: Bitmap?,
    val reading: Boolean = true,
    val phrases: List<SignPhrase> = emptyList(),
    val selected: Set<Int> = emptySet(),
    val error: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = VocabStore.get(app)
    private val config = SupabaseConfig.get(app)
    val connection = Connection(app)
    private val recorder = WavRecorder()
    private val contextSetting = ContextSetting(app)
    val captureContext: StateFlow<CaptureContext> = contextSetting.current
    private var player: MediaPlayer? = null

    val entries: StateFlow<List<VocabEntry>> = store.entries
    val supabase: StateFlow<SupabaseConfig.State> = config.state

    /** The clip that is being recorded now, or null. */
    private val _recording = MutableStateFlow<Clip?>(null)
    val recording: StateFlow<Clip?> = _recording.asStateFlow()

    /**
     * The word that is being recorded: a Thai clip and an optional English clip, kept until
     * the user taps Send (or discards both). Saved in the settings, so it survives a restart.
     */
    private val draftPrefs = app.getSharedPreferences("draft", android.content.Context.MODE_PRIVATE)
    private val _draft = MutableStateFlow(loadDraft())
    val draft: StateFlow<Draft?> = _draft.asStateFlow()

    /** Recent loudness values (0..1), newest last, for the waveform while recording. */
    private val _levels = MutableStateFlow<List<Float>>(emptyList())
    val levels: StateFlow<List<Float>> = _levels.asStateFlow()

    /** The entry whose audio is playing, and how far it has played (0..1). */
    private val _playingId = MutableStateFlow<String?>(null)
    val playingId: StateFlow<String?> = _playingId.asStateFlow()
    private val _playProgress = MutableStateFlow(0f)
    val playProgress: StateFlow<Float> = _playProgress.asStateFlow()
    private var progressJob: Job? = null

    // In-app update from the "latest" GitHub release.
    private val updater = Updater(app)
    private val _update = MutableStateFlow<Updater.Available?>(null)
    val update: StateFlow<Updater.Available?> = _update.asStateFlow()
    /** Download progress 0..1 while an update downloads, else null. */
    private val _updateProgress = MutableStateFlow<Float?>(null)
    val updateProgress: StateFlow<Float?> = _updateProgress.asStateFlow()
    private var lastUpdateCheck = 0L

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private var currentFile: File? = null

    init {
        // Uploads and transcribes anything that is still waiting.
        SyncWorker.schedule(app)
    }

    fun setContext(value: CaptureContext) = contextSetting.set(value)

    // Context labels: built-in plus the user's own (synced with the table capture_contexts).
    private val catalog = ContextCatalog.get(app)
    val contextOptions: StateFlow<List<CaptureContext>> = catalog.selectable
    val customContexts: StateFlow<List<CustomContext>> = catalog.customs

    fun addContext(label: String) {
        if (label.isBlank()) return
        catalog.add(label)
        SyncWorker.schedule(getApplication())
    }

    fun renameContext(key: String, label: String) {
        if (label.isBlank()) return
        catalog.rename(key, label)
        afterContextChange()
    }

    /** Deletes a label (or hides it on the server when words still use it). */
    fun removeContext(key: String) {
        catalog.remove(key)
        afterContextChange()
    }

    /** Shows new label names in the list and in the selection; uploads the change. */
    private fun afterContextChange() {
        store.refresh()
        contextSetting.recheck()
        SyncWorker.schedule(getApplication())
    }

    val nativeMode: StateFlow<Boolean> = contextSetting.native
    fun setNativeMode(value: Boolean) = contextSetting.setNative(value)

    fun recheckContext() = contextSetting.recheck()

    // Photo mode: the main button takes a photo of a sign instead of recording a clip.
    private val modePrefs = app.getSharedPreferences("capture_mode", android.content.Context.MODE_PRIVATE)
    private val _photoMode = MutableStateFlow(modePrefs.getBoolean("photo", false))
    val photoMode: StateFlow<Boolean> = _photoMode.asStateFlow()

    fun setPhotoMode(value: Boolean) {
        _photoMode.value = value
        modePrefs.edit().putBoolean("photo", value).apply()
    }

    val signReader = SignReader(app)

    /** The Sign screen, or null when the screen is closed. */
    private val _sign = MutableStateFlow<SignState?>(null)
    val sign: StateFlow<SignState?> = _sign.asStateFlow()

    /** Decodes the photo and reads the sign. [closeSign] cancels it. */
    private var signJob: Job? = null

    /**
     * Opens the Sign screen at once, decodes the photo at [uri] and sends it to the server.
     * A photo from the camera (a cache file) is deleted after it is decoded.
     */
    fun openSign(uri: Uri) {
        signJob?.cancel()
        _sign.value = SignState(photo = null)
        signJob = viewModelScope.launch {
            val photo = try {
                signReader.load(uri)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _sign.value = null
                showMessage("Cannot open the photo: ${e.message}")
                return@launch
            }
            signReader.deleteCameraFile(uri)
            readSign(photo)
        }
    }

    /** Sends the current photo to the server again. */
    fun retrySign() {
        val photo = _sign.value?.photo ?: return
        signJob?.cancel()
        signJob = viewModelScope.launch { readSign(photo) }
    }

    private suspend fun readSign(photo: Bitmap) {
        _sign.value = SignState(photo)
        val next = try {
            val phrases = signReader.read(photo)
            SignState(photo, reading = false, phrases = phrases,
                error = if (phrases.isEmpty()) "No Thai text found" else null)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SignState(photo, reading = false, error = readError(e))
        }
        // The user can close the screen while the server works: then the answer is not shown.
        if (_sign.value?.photo === photo) _sign.value = next
    }

    /** The short text that the Sign screen shows when the server could not read the photo. */
    private fun readError(e: Exception): String = when (e) {
        is java.net.SocketTimeoutException -> "The server did not answer in time. Try again."
        is HttpException -> {
            // The server function answers {"error": "..."} when it fails.
            val error = runCatching { org.json.JSONObject(e.body).optString("error") }
                .getOrNull()?.takeIf { it.isNotBlank() }
            if (error != null) "The server could not read the sign: ${error.take(200)}"
            else "The server could not read the sign (HTTP ${e.code})."
        }
        is IOException -> "No internet connection."
        else -> e.message ?: "Cannot read the sign"
    }

    /** Selects the phrase, or removes the selection. */
    fun toggleSignPhrase(index: Int) {
        val s = _sign.value ?: return
        _sign.value = s.copy(selected = if (index in s.selected) s.selected - index else s.selected + index)
    }

    fun closeSign() {
        signJob?.cancel() // also stops a read that is still running
        signJob = null
        _sign.value = null
    }

    private var signSaveJob: Job? = null

    /** Saves one word per selected phrase, each with a cut-out of the sign, and closes the screen. */
    fun saveSign() {
        if (signSaveJob?.isActive == true) return // a second tap on Save while the first one works
        val s = _sign.value ?: return
        val photo = s.photo ?: return
        val chosen = s.selected.sorted().mapNotNull { s.phrases.getOrNull(it) }
        if (chosen.isEmpty()) return
        val context = contextSetting.current.value
        val dir = File(getApplication<Application>().filesDir, "handwriting")
        signSaveJob = viewModelScope.launch {
            val files = mutableListOf<File>()
            try {
                withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val rows = chosen.mapIndexed { n, phrase ->
                        val id = UUID.randomUUID().toString()
                        val file = File(dir, "$id.png")
                        files += file
                        signReader.saveCutOut(photo, phrase.box, file)
                        // The list shows the newest word first: the first phrase gets the latest
                        // time, so the words are in the list in the order of the sign.
                        val time = now + (chosen.size - 1 - n)
                        VocabEntry(
                            id = id, thai = phrase.thai, alternatives = emptyList(), notes = null,
                            audioFile = null, capturedAt = time, updatedAt = time, context = context,
                            source = "phone_sign", imageFile = file.absolutePath, imagesUploaded = false,
                            transcription = Transcription.MANUAL, dirty = true, audioUploaded = false,
                            deleted = false,
                        )
                    }
                    // One transaction: after an error no row is saved, so a second tap on Save
                    // does not make duplicates.
                    store.insertAll(rows)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                files.forEach { it.delete() }
                showMessage("Cannot save: ${e.message ?: e.javaClass.simpleName}")
                return@launch
            }
            contextSetting.touch()
            SyncWorker.schedule(getApplication())
            closeSign()
        }
    }

    /** Removes the picture (the cut-out of a sign) from the word; the word itself stays. */
    fun removePicture(entry: VocabEntry) {
        entry.imageFile?.let { File(it).delete() }
        entry.englishImageFile?.let { File(it).delete() }
        store.update(entry.copy(imageFile = null, englishImageFile = null, imagesUploaded = true, imageCleared = true))
        SyncWorker.schedule(getApplication())
    }

    private var pressedAt = 0L
    private var tailJob: Job? = null

    /** Starts recording the Thai or the English clip of the draft. */
    fun startRecording(clip: Clip) {
        // A new press during the 0.5 s tail of the previous clip: finish that clip first.
        tailJob?.let { it.cancel(); tailJob = null; finishRecording() }
        if (recorder.isRecording) return
        val d = _draft.value ?: Draft(UUID.randomUUID().toString(), null, null, nativeMode.value)
        val name = when {
            clip == Clip.ENGLISH -> "${d.id}-en.wav"
            nativeMode.value -> "native_${d.id}.wav"
            else -> "${d.id}.wav"
        }
        val file = File(getApplication<Application>().filesDir, "audio/$name")
        try {
            stopPlayback()
            _levels.value = emptyList()
            recorder.start(file) { level ->
                _levels.value = (_levels.value + level).takeLast(MAX_LEVELS)
            }
        } catch (e: Exception) {
            showMessage("Microphone error: ${e.message}")
            return
        }
        setDraft(d)
        currentFile = file
        pressedAt = System.currentTimeMillis()
        _recording.value = clip
    }

    /**
     * Called when the button is released. A very short press is discarded. Otherwise the
     * recorder continues for [TAIL_MS], because people often release the button while they
     * say the last sound (for example an unreleased final -t, -p or -k in Thai).
     */
    fun stopRecording() {
        if (!recorder.isRecording || tailJob != null) return
        if (System.currentTimeMillis() - pressedAt < MIN_DURATION_MS) {
            recorder.stop()
            val clip = _recording.value
            _recording.value = null
            val file = currentFile
            currentFile = null
            file?.delete()
            // The recorder wrote over an earlier clip with the same file name: that clip is gone.
            val d = _draft.value
            val earlier = if (clip == Clip.THAI) d?.thaiFile else d?.englishFile
            setDraft(if (earlier == file?.absolutePath) d?.without(clip) else d)
            showMessage("Hold the button while you speak")
            return
        }
        tailJob = viewModelScope.launch {
            delay(TAIL_MS)
            tailJob = null
            finishRecording()
        }
    }

    private fun finishRecording() {
        if (!recorder.isRecording) return
        recorder.stop()
        val clip = _recording.value ?: return
        _recording.value = null
        val file = currentFile ?: return
        currentFile = null
        val d = _draft.value ?: return
        if (clip == Clip.ENGLISH) return setDraft(d.copy(englishFile = file.absolutePath))
        // A Thai clip recorded again with the other "Native speaker" setting has another file name.
        if (d.thaiFile != null && d.thaiFile != file.absolutePath) File(d.thaiFile).delete()
        setDraft(d.copy(thaiFile = file.absolutePath, native = file.name.startsWith("native_")))
    }

    /** Saves the draft as a new word. The Thai clip is required; the English clip is optional. */
    fun send(): VocabEntry? {
        val d = _draft.value ?: return null
        val thai = d.thaiFile ?: return null
        stopPlayback()
        val now = System.currentTimeMillis()
        val entry = VocabEntry(
            id = d.id, thai = null, alternatives = emptyList(), notes = null,
            // A native speaker's recording goes to the native fields, not to "my recording".
            audioFile = if (d.native) null else thai,
            nativeAudioFile = if (d.native) thai else null,
            nativeAudioUploaded = !d.native,
            nativeAudioSource = if (d.native) {
                "human:" + (contextSetting.current.value.teacher?.let { "Kru $it" } ?: "native speaker")
            } else null,
            englishAudioFile = d.englishFile,
            capturedAt = now, updatedAt = now,
            transcription = Transcription.PENDING, dirty = true, audioUploaded = false, deleted = false,
            context = contextSetting.current.value,
        )
        store.insert(entry)
        setDraft(null)
        contextSetting.touch()
        // The sync job uploads the clips and gets the Thai text from ElevenLabs.
        SyncWorker.schedule(getApplication())
        return entry
    }

    /** Deletes one clip of the draft. */
    fun discard(clip: Clip) {
        val d = _draft.value ?: return
        stopPlayback()
        (if (clip == Clip.THAI) d.thaiFile else d.englishFile)?.let { File(it).delete() }
        setDraft(d.without(clip))
    }

    /** Plays one clip of the draft, or stops it when it is already playing. */
    fun playDraft(clip: Clip) {
        val d = _draft.value ?: return
        val path = (if (clip == Clip.THAI) d.thaiFile else d.englishFile) ?: return
        playFile("draft-${clip.name}", path)
    }

    private fun setDraft(d: Draft?) {
        val clean = d?.takeIf { it.thaiFile != null || it.englishFile != null || _recording.value != null }
        _draft.value = d
        draftPrefs.edit().apply {
            if (clean == null) clear() else {
                putString("id", clean.id)
                putString("thai", clean.thaiFile)
                putString("english", clean.englishFile)
                putBoolean("native", clean.native)
            }
        }.apply()
    }

    private fun loadDraft(): Draft? {
        val id = draftPrefs.getString("id", null) ?: return null
        fun existing(key: String) = draftPrefs.getString(key, null)?.takeIf { File(it).exists() }
        val d = Draft(id, existing("thai"), existing("english"), draftPrefs.getBoolean("native", false))
        return d.takeIf { it.thaiFile != null || it.englishFile != null }
    }

    /** Runs speech recognition again, for an entry where it failed. */
    fun retryTranscription(entry: VocabEntry) {
        if (entry.audioFile == null && entry.nativeAudioFile == null) return
        store.update(entry.copy(transcription = Transcription.PENDING, transcriptionError = null))
        SyncWorker.schedule(getApplication())
    }

    /** Adds an entry without audio (for example a word read on a sign). */
    fun addTyped(thai: String, notes: String?) {
        val now = System.currentTimeMillis()
        store.insert(
            VocabEntry(
                id = UUID.randomUUID().toString(), thai = thai.trim(), alternatives = emptyList(),
                notes = notes?.trim()?.ifEmpty { null }, audioFile = null, capturedAt = now, updatedAt = now,
                transcription = Transcription.MANUAL, dirty = true, audioUploaded = false, deleted = false,
                context = contextSetting.current.value,
            )
        )
        contextSetting.touch()
        SyncWorker.schedule(getApplication())
    }

    fun saveEdit(entry: VocabEntry, thai: String, notes: String, context: CaptureContext = entry.context) {
        val newThai = thai.trim().ifEmpty { null }
        // Keep the recogniser's other candidates, including the old main one.
        val alts = (listOfNotNull(entry.thai) + entry.alternatives).filter { it != newThai }.distinct()
        store.update(
            entry.copy(
                thai = newThai,
                alternatives = alts,
                notes = notes.trim().ifEmpty { null },
                context = context,
                transcription = if (newThai != entry.thai) Transcription.MANUAL else entry.transcription,
                // New Thai text: the server adds a new meaning and romanization.
                english = if (newThai != entry.thai) null else entry.english,
                romanization = if (newThai != entry.thai) null else entry.romanization,
            )
        )
        SyncWorker.schedule(getApplication())
    }

    /** Removes the learner's own recording from the word; the word itself stays. */
    fun removeOwnRecording(entry: VocabEntry) {
        if (_playingId.value == entry.id) stopPlayback()
        entry.audioFile?.let { File(it).delete() }
        store.update(entry.copy(audioFile = null, audioUploaded = false))
        SyncWorker.schedule(getApplication())
    }

    /** Removes the English clip from the word; the word itself stays. */
    fun removeEnglishClip(entry: VocabEntry) {
        if (_playingId.value?.startsWith(entry.id) == true) stopPlayback()
        entry.englishAudioFile?.let { File(it).delete() }
        store.update(entry.copy(englishAudioFile = null))
        SyncWorker.schedule(getApplication())
    }

    /** Removes the native pronunciation clip from the word; the word itself stays. */
    fun removeNativeClip(entry: VocabEntry) {
        if (_playingId.value == entry.id) stopPlayback()
        entry.nativeAudioFile?.let { File(it).delete() }
        store.update(
            entry.copy(
                nativeAudioFile = null, nativeAudioPath = null, nativeAudioSource = null,
                nativeAudioUploaded = true, nativeCleared = true,
            )
        )
        SyncWorker.schedule(getApplication())
    }

    fun delete(entry: VocabEntry) {
        store.markDeleted(entry.id)
        SyncWorker.schedule(getApplication())
    }

    /** Plays the clip, or stops it when it is already playing. */
    fun play(entry: VocabEntry) {
        if (_playingId.value == entry.id) return stopPlayback()
        // The "Native speaker" switch decides which clip plays; the other is the fallback.
        val path = (if (nativeMode.value) entry.nativeAudioFile ?: entry.audioFile
                    else entry.audioFile ?: entry.nativeAudioFile) ?: return
        if (!File(path).exists()) {
            syncNow()
            return showMessage("Audio is still downloading – try again in a moment")
        }
        playFile(entry.id, path)
    }

    /** Plays the English clip of a word, or stops it. */
    fun playEnglish(entry: VocabEntry) {
        val path = entry.englishAudioFile ?: return
        if (!File(path).exists()) {
            syncNow()
            return showMessage("Audio is still downloading – try again in a moment")
        }
        playFile("${entry.id}-en", path)
    }

    /** Plays a file; [key] marks what plays (an entry id, or a draft clip). */
    private fun playFile(key: String, path: String) {
        if (_playingId.value == key) return stopPlayback()
        stopPlayback()
        val mp = try {
            MediaPlayer().apply {
                setDataSource(path)
                prepare()
                start()
            }
        } catch (e: Exception) {
            return showMessage("Cannot play: ${e.message}")
        }
        mp.setOnCompletionListener { if (player === it) stopPlayback() }
        player = mp
        _playingId.value = key
        _playProgress.value = 0f
        progressJob = viewModelScope.launch {
            while (isActive) {
                val p = player ?: break
                val duration = p.duration.coerceAtLeast(1)
                _playProgress.value = (p.currentPosition.toFloat() / duration).coerceIn(0f, 1f)
                delay(40)
            }
        }
    }

    private fun stopPlayback() {
        progressJob?.cancel()
        progressJob = null
        player?.release()
        player = null
        _playingId.value = null
        _playProgress.value = 0f
    }

    fun syncNow() = connection.syncNow()

    /** Checks GitHub for a newer build, at most every 10 minutes. */
    fun checkForUpdate() {
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheck < 10 * 60_000) return
        lastUpdateCheck = now
        viewModelScope.launch { _update.value = updater.check() }
    }

    fun installUpdate() {
        if (_updateProgress.value != null) return
        _updateProgress.value = 0f
        viewModelScope.launch {
            try {
                val apk = updater.download { p -> _updateProgress.value = p }
                updater.install(apk)
            } catch (e: Exception) {
                showMessage("Update failed: ${e.message}")
            } finally {
                _updateProgress.value = null
            }
        }
    }

    fun showMessage(text: String) {
        _message.value = text
        viewModelScope.launch {
            delay(2500)
            if (_message.value == text) _message.value = null
        }
    }

    override fun onCleared() {
        recorder.stop()
        stopPlayback()
    }

    private companion object {
        const val MIN_DURATION_MS = 400L
        const val TAIL_MS = 500L
        const val MAX_LEVELS = 60
    }
}
