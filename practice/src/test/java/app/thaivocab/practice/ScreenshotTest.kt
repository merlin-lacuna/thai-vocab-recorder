package app.thaivocab.practice

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.thaivocab.core.update.Updater
import app.thaivocab.practice.audio.Clip
import app.thaivocab.practice.audio.Mode
import app.thaivocab.practice.audio.RATE
import app.thaivocab.practice.audio.timeline
import app.thaivocab.practice.audio.waveDrawing
import app.thaivocab.practice.ui.LocalPlayClock
import app.thaivocab.practice.ui.Detail
import app.thaivocab.practice.ui.Phase
import app.thaivocab.practice.ui.Playhead
import app.thaivocab.practice.ui.PracticeActions
import app.thaivocab.practice.ui.PracticeScreen
import app.thaivocab.practice.ui.Screen
import app.thaivocab.practice.ui.emptyMessage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test

/**
 * Draws the screens of the practice app with sample data (no phone, no server) and saves PNG files.
 * Run:  ./gradlew :practice:recordPaparazziDebug
 * Output: practice/src/test/snapshots/images/
 */
class ScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, maxPercentDifference = 0.1)

    private class Sample(
        s: Screen, level: List<Float> = emptyList(), newVersion: Updater.Available? = null, earlier: Boolean = false,
        phrases: Boolean = false, empty: Boolean = false, speed: Int = 100,
    ) : PracticeActions {
        override val screen = MutableStateFlow(s)
        override val phrasesOnly = MutableStateFlow(phrases)
        override fun setPhrasesOnly(on: Boolean) {}
        override val listIds = MutableStateFlow(if (empty) emptySet() else setOf("i1", "i2"))
        override fun addText(text: String) {}
        override fun addFromVocabulary(word: Word) {}
        override fun editWord(old: Word, new: Word) {}
        override fun setInList(itemId: String, on: Boolean) {}
        override fun openList() {}
        override fun closeList() {}
        override fun practise(itemId: String) {}
        override val thaiSpeed = MutableStateFlow(speed)
        override fun nextThaiSpeed() {}
        override val serviceOff = MutableStateFlow<String?>(null)
        override val levels = MutableStateFlow(level)
        override val update = MutableStateFlow(newVersion)
        override val updateProgress = MutableStateFlow<Float?>(null)
        override val email = "me@example.com"
        override val earlierFailed = MutableStateFlow(earlier)
        override fun signIn(email: String, password: String, onError: (String) -> Unit) {}
        override fun signOut() {}
        override fun setServiceOff(service: String?) {}
        override fun play(mode: Mode) {}
        override fun recordStart() {}
        override fun recordStop() {}
        override fun score(value: Int) {}
        override fun changeScore() {}
        override fun retryEarlier() {}
        override fun discardEarlier() {}
        override fun setAttemptScore(attempt: Attempt, value: Int) {}
        override fun retry() {}
        override fun again() {}
        override fun next() {}
        override fun openStats() {}
        override fun closeStats() {}
        override fun openItem(row: StatRow) {}
        override fun closeItem() {}
        override fun playAttempt(attempt: Attempt) {}
        override fun deleteAttempt(attempt: Attempt) {}
        override fun installUpdate() {}
    }

    private val phrase = Item(
        "i1", "ผมอยากไปกินข้าวที่ร้านนี้", "phǒm yàak bpai gin khâao thîi ráan níi", "I want to go and eat at this restaurant",
        "phrase", listOf("ผม", "อยาก", "ไป", "กิน", "ข้าว", "ที่", "ร้าน", "นี้"), "u1/native/i1.mp3",
        List(8) { it * 0.3 to it * 0.3 + 0.3 },
    )
    private val word = Item("i2", "ผู้ใหญ่", "phûu-yài", "adult", "word", listOf("ผู้ใหญ่"), "u1/native/i2.mp3", null)
    private val khao = Item(
        "i6", "เขาเข้ามากินข้าวขาวตอนดูข่าว", "kǎo kâo maa gin kâao kǎao dtɔɔn duu kàao", "He comes in to eat white rice while watching the news.",
        "phrase", listOf("เขา", "เข้า", "มา", "กิน", "ข้าว", "ขาว", "ตอน", "ดู", "ข่าว"), "u1/native/i6.wav", null,
        "เขา he · เข้า enter · ข้าว rice · ขาว white · ข่าว news",
    )
    private val longPhrase = Item(
        "i3", "พรุ่งนี้เช้าผมจะไปตลาดกับเพื่อนเพื่อซื้อผลไม้และผักสด",
        "phrûng-níi cháo phǒm jà bpai dtà-làat gàp phûean phûea súe phǒn-lá-máai láe phàk sòt",
        "Tomorrow morning I will go to the market with a friend to buy fruit and fresh vegetables",
        "phrase", listOf("พรุ่งนี้", "เช้า", "ผม", "จะ", "ไป", "ตลาด", "กับ", "เพื่อน", "เพื่อ", "ซื้อ", "ผลไม้", "และ", "ผัก", "สด"),
        "u1/native/i3.mp3", null,
    )

    // --- Sample sound: silence, then one burst of a 180 Hz sine for each word ---

    /** A clip with [lead] seconds of silence, then a burst for each value of [loud] (its loudness), one each [step] seconds. */
    private fun speech(lead: Double, step: Double, loud: List<Double>): Clip {
        val out = FloatArray(((lead + step * loud.size + 0.2) * RATE).toInt())
        loud.forEachIndexed { n, a ->
            val from = ((lead + n * step) * RATE).toInt()
            val len = (step * 0.85 * RATE).toInt()
            for (i in 0 until len) {
                val envelope = Math.pow(Math.sin(Math.PI * i / len), 0.6 + 0.25 * (n % 3))
                out[from + i] = (a * envelope * Math.sin(2 * Math.PI * 180 * i / RATE)).toFloat()
            }
        }
        return Clip(out)
    }
    private fun times(lead: Double, step: Double, n: Int) = List(n) { lead + it * step to lead + it * step + step * 0.85 }

    private val thaiClip = speech(0.2, 0.30, listOf(0.5, 0.8, 0.35, 0.7, 0.9, 0.3, 0.75, 0.55))
    private val meClip = speech(0.5, 0.38, listOf(0.25, 0.3, 0.2, 0.4, 0.22, 0.12, 0.35, 0.3))
    private val thaiTimes = times(0.2, 0.30, 8)
    private val meTimes = times(0.5, 0.38, 8)
    private val wordClip = speech(0.3, 0.7, listOf(0.6, 0.9))

    /** The Thai wave only, as before a recording. */
    private val thaiWave = waveDrawing(thaiClip, null)
    private val wordWave = waveDrawing(wordClip, null)
    /** Both waves, made with the word times of both clips. */
    private val bothWaves = waveDrawing(thaiClip, meClip, thaiTimes, meTimes)

    /** The value of the clock in the pictures. */
    private val now = 1_000_000L

    /** The round while the button [mode] plays, [done] (0..1) of the way through the playhead movements. */
    private fun Screen.Round.playing(mode: Mode, done: Double): Screen.Round {
        val segments = timeline(mode, waves!!.axis, thaiTimes, meTimes)
        val end = segments.maxOf { it.startMs + it.durationMs }
        return copy(playing = mode, playhead = Playhead(segments, now - (end * done).toLong()))
    }

    private fun attempt(
        elevenlabs: Heard, paxa: Heard, explanation: String? = null, id: String = "a1",
        date: String = "2026-12-12T08:05:00+00:00", score: Int? = null, clip: Boolean = true,
    ) = Attempt(id, "i1", date, score, if (clip) "u1/practice/$id.wav" else null, elevenlabs, paxa, explanation, null)

    private val same = Heard("ผมอยากไปกินข้าวที่ร้านนี้", true, null)
    private val twoMatches = attempt(same, same)
    private val oneMismatch = attempt(
        same, Heard("ผมอยากไปกินเขาที่ร้านนี้", false, null),
        "Paxa heard เขา (khǎo) in place of ข้าว (khâao). The likely cause is the vowel length: the vowel of ข้าว is long. " +
            "Hold the vowel longer and let the tone fall.",
    )
    private val oneFailed = attempt(same, Heard(null, null, "Paxa did not answer (HTTP 503)."))

    private fun shot(
        s: Screen, dark: Boolean = false, level: List<Float> = emptyList(), newVersion: Updater.Available? = null,
        earlier: Boolean = false, phrases: Boolean = false, empty: Boolean = false, speed: Int = 100,
    ) =
        paparazzi.snapshot {
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(primary = Color(0xFF8AB4F8)) else lightColorScheme(primary = Color(0xFF13315C)),
            ) { CompositionLocalProvider(LocalPlayClock provides { now }) { PracticeScreen(Sample(s, level, newVersion, earlier, phrases, empty, speed)) } }
        }

    private fun scored(result: Attempt?, error: String? = null, score: Int = 4, item: Item = phrase) =
        Screen.Round(
            item, Phase.Scored, canWordByWord = result != null, score = score, attempt = result, serverError = error,
            waves = bothWaves,
        )
    private val listenRound = Screen.Round(phrase, Phase.Listen, waves = thaiWave)
    private val compareRound = Screen.Round(phrase, Phase.Compare, canWordByWord = true, attempt = oneMismatch, waves = bothWaves)

    private val words = listOf(
        Word("i1", "ผมอยากไปกินข้าวที่ร้านนี้", "phǒm yàak bpai gin khâao thîi ráan níi", "I want to go and eat at this restaurant"),
        Word("i2", "ผู้ใหญ่", "phûu-yài", "adult"),
        Word("i6", khao.thai, khao.romanization, khao.english, khao.note),
    )
    @Test fun listenSlow() = shot(Screen.Round(khao, Phase.Listen, waves = thaiWave), speed = 50)
    @Test fun compareSlowDark() = shot(Screen.Round(khao, Phase.Compare, waves = bothWaves), dark = true, speed = 75)
    @Test fun listenNoteWords() = shot(Screen.Round(khao, Phase.Listen, waves = thaiWave))
    @Test fun compareNoteWords() = shot(Screen.Round(khao, Phase.Compare, waves = bothWaves))
    @Test fun listenRemoved() = shot(listenRound, empty = true)
    @Test fun myListAdding() = shot(Screen.MyList(words, words, adding = "ขอโทษที่มาสาย"))
    @Test fun myListWord() = paparazzi.snapshot {
        MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF13315C))) {
            app.thaivocab.practice.ui.WordDialog(Sample(Screen.MyList(words, words)), words[2]) {}
        }
    }
    @Test fun myList() = shot(
        Screen.MyList(words, words + Word("i4", "กระดานดำ", "grà-daan-dam", "blackboard") + Word("i5", "น้ำ", "náam", "water")),
    )
    @Test fun myListEmpty() = shot(Screen.MyList(emptyList(), words), empty = true)
    @Test fun login() = shot(Screen.Login)
    @Test fun listen() = shot(listenRound)
    @Test fun listenDark() = shot(listenRound, dark = true)
    // "Thai" plays: the playhead is at about 40 % of the wave.
    @Test fun listenPlaying() = shot(listenRound.playing(Mode.THAI, 0.4))
    @Test fun listenPlayingDark() = shot(listenRound.playing(Mode.THAI, 0.4), dark = true)
    @Test fun listenWord() = shot(
        Screen.Round(word, Phase.Listen, waves = wordWave).playing(Mode.THAI, 0.7), newVersion = Updater.Available(12, "0.1.12"),
    )
    @Test fun listenRecording() = shot(
        listenRound.copy(recording = true),
        level = List(60) { i -> if (i < 15) 0f else (0.05f + 0.6f * kotlin.math.abs(kotlin.math.sin(i / 3.0)).toFloat()) },
    )
    @Test fun listenNote() = shot(
        Screen.Round(word, Phase.Listen, note = "The recording was too short. Hold the button while you speak.", waves = wordWave),
    )
    // A long phrase with the update banner: all buttons are on the screen; the wave gets the height that is left, or is not drawn.
    @Test fun listenLongPhraseBanner() = shot(
        Screen.Round(longPhrase, Phase.Listen, waves = thaiWave), newVersion = Updater.Available(12, "0.1.12"),
    )
    @Test fun compareLongPhraseBanner() = shot(
        Screen.Round(longPhrase, Phase.Compare, waves = bothWaves), newVersion = Updater.Available(12, "0.1.12"), dark = true,
    )
    // The server has answered in the "compare" pictures: the transcriptions must not be visible.
    @Test fun compare() = shot(compareRound)
    // The word times of the recording have not arrived: the trimmed clips at speed 1.
    @Test fun compareWordByWordOff() = shot(
        Screen.Round(phrase, Phase.Compare, waves = waveDrawing(thaiClip, meClip)).playing(Mode.ME, 0.5),
    )
    @Test fun compareDark() = shot(compareRound, dark = true)
    @Test fun compareOverlay() = shot(compareRound.playing(Mode.OVERLAY, 0.4))
    @Test fun compareOverlayDark() = shot(compareRound.playing(Mode.OVERLAY, 0.4), dark = true)
    @Test fun compareThaiThenMeDark() = shot(compareRound.playing(Mode.THAI_THEN_ME, 0.75), dark = true)
    @Test fun scoredTwoMatches() = shot(scored(twoMatches, score = 5))
    @Test fun scoredMismatch() = shot(scored(oneMismatch, score = 3))
    @Test fun scoredMismatchDark() = shot(scored(oneMismatch, score = 3), dark = true)
    @Test fun scoredOneFailed() = shot(scored(oneFailed))
    // After a tap on "Your score: 3": the five buttons in place of the line; the transcriptions stay.
    @Test fun scoredChangeScore() = shot(scored(oneMismatch, score = 3).copy(changeScore = true))
    @Test fun scoredPlaybackFailed() = shot(scored(twoMatches).copy(note = "Playback failed."))
    // The attempt of the round before has a score, and its save failed.
    @Test fun listenEarlierFailed() = shot(Screen.Round(word, Phase.Listen, waves = wordWave), earlier = true)
    @Test fun loadingEarlierFailed() = shot(Screen.Loading("Preparing the item… The first time can take a minute."), earlier = true)
    @Test fun scoredWaiting() = shot(scored(null))
    @Test fun scoredSaveFailed() = shot(scored(null, error = "No connection to the server.", item = word))
    @Test fun empty() = shot(Screen.Empty(emptyMessage(phrasesOnly = false)), empty = true)
    @Test fun phrasesOnly() = shot(listenRound, phrases = true)
    @Test fun phrasesOnlyDark() = shot(compareRound, dark = true, phrases = true)
    @Test fun phrasesOnlyEmpty() = shot(Screen.Empty(emptyMessage(phrasesOnly = true)), phrases = true)
    @Test fun loading() = shot(Screen.Loading("Preparing the item… The first time can take a minute."))
    @Test fun loadingError() = shot(Screen.Failed("The item has no model recording", canNext = true))

    private val rows = listOf(
        StatRow("i1", "ผมอยากไปกินข้าวที่ร้านนี้", "phǒm yàak bpai gin khâao thîi ráan níi", "I want to go and eat at this restaurant",
            6, 2.5, 2.4, 2, 6, 3, 5, 3, 5, "2026-12-12T08:05:00+00:00"),
        StatRow("i2", "ผู้ใหญ่", "phûu-yài", "adult", 4, 3.3, 3.3, 3, 4, 2, 4, 1, 4, "2026-12-11T08:05:00+00:00"),
        StatRow("i3", "น้ำ", "náam", "water", 1, 4.0, 4.0, 1, 1, 0, 0, 0, 1, "2026-12-10T08:05:00+00:00"),
        StatRow("i4", "กระดานดำ", "grà-daan-dam", "blackboard", 9, 4.6, 4.8, 9, 9, 8, 9, 0, 5, "2026-12-09T08:05:00+00:00"),
    )

    @Test fun stats() = shot(Screen.Stats(rows, elevenlabsAgree = 82, paxaAgree = 74))
    @Test fun statsNoAttempts() = shot(Screen.Stats(emptyList()))
    @Test fun statsLoading() = shot(Screen.Stats())
    @Test fun statsAttempts() = shot(Screen.Stats(rows, 82, 74, detail = Detail(
        rows[0],
        listOf(
            // No score: the two match marks of this attempt must not be visible.
            attempt(same, Heard("ผมอยากไปกินเขาที่ร้านนี้", false, null), id = "a5", date = "2026-12-12T09:30:00+00:00"),
            attempt(same, same, id = "a4", date = "2026-12-12T08:05:00+00:00", score = 4),
            attempt(same, Heard("ผมอยากไปกินเขาที่ร้านนี้", false, null), id = "a3", date = "2026-12-11T19:40:00+00:00", score = 2),
            attempt(same, Heard(null, null, "HTTP 503"), id = "a2", date = "2026-12-03T07:15:00+00:00", score = 3),
            attempt(Heard("ผม", false, null), Heard("ผม", false, null), id = "a1", date = "2026-11-02T07:15:00+00:00", score = 1, clip = false),
        ),
        playingId = "a3",
    )))
    @Test fun statsAttemptsDark() = shot(Screen.Stats(rows, 82, 74, detail = Detail(
        rows[0],
        listOf(
            attempt(same, same, id = "a4", score = 4),
            attempt(same, Heard("ผมอยากไปกินเขาที่ร้านนี้", false, null), id = "a3", score = 2),
        ),
    )), dark = true)
}
