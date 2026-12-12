package app.thaivocab.practice

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.thaivocab.core.sync.LabelOption
import app.thaivocab.core.update.Updater
import app.thaivocab.practice.audio.Mode
import app.thaivocab.practice.ui.Detail
import app.thaivocab.practice.ui.Phase
import app.thaivocab.practice.ui.PracticeActions
import app.thaivocab.practice.ui.PracticeScreen
import app.thaivocab.practice.ui.Screen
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
    ) : PracticeActions {
        override val screen = MutableStateFlow(s)
        override val labels = MutableStateFlow(listOf(
            LabelOption("lingping_club", "Lingping"), LabelOption("Boom", "Kru Boom"), LabelOption("Ae", "Kru Ae"),
        ))
        override val selected = MutableStateFlow(setOf("Boom", "Ae"))
        override val serviceOff = MutableStateFlow<String?>(null)
        override val levels = MutableStateFlow(level)
        override val update = MutableStateFlow(newVersion)
        override val updateProgress = MutableStateFlow<Float?>(null)
        override val email = "me@example.com"
        override val earlierFailed = MutableStateFlow(earlier)
        override fun signIn(email: String, password: String, onError: (String) -> Unit) {}
        override fun signOut() {}
        override fun setLabels(values: Set<String>) {}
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
        earlier: Boolean = false,
    ) =
        paparazzi.snapshot {
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(primary = Color(0xFF8AB4F8)) else lightColorScheme(primary = Color(0xFF13315C)),
            ) { PracticeScreen(Sample(s, level, newVersion, earlier)) }
        }

    private fun scored(result: Attempt?, error: String? = null, score: Int = 4, item: Item = phrase) =
        Screen.Round(item, Phase.Scored, canWordByWord = result != null, score = score, attempt = result, serverError = error)

    @Test fun login() = shot(Screen.Login)
    @Test fun listen() = shot(Screen.Round(phrase, Phase.Listen))
    @Test fun listenWord() = shot(Screen.Round(word, Phase.Listen, playing = Mode.THAI), newVersion = Updater.Available(12, "0.1.12"))
    @Test fun listenRecording() = shot(
        Screen.Round(phrase, Phase.Listen, recording = true),
        level = List(60) { i -> if (i < 15) 0f else (0.05f + 0.6f * kotlin.math.abs(kotlin.math.sin(i / 3.0)).toFloat()) },
    )
    @Test fun listenNote() = shot(Screen.Round(word, Phase.Listen, note = "The recording was too short. Hold the button while you speak."))
    // The server has answered in both "compare" pictures: the transcriptions must not be visible.
    @Test fun compare() = shot(Screen.Round(phrase, Phase.Compare, canWordByWord = true, attempt = oneMismatch))
    @Test fun compareWordByWordOff() = shot(Screen.Round(phrase, Phase.Compare, playing = Mode.ME))
    @Test fun compareDark() = shot(Screen.Round(phrase, Phase.Compare, canWordByWord = true, attempt = oneMismatch), dark = true)
    @Test fun scoredTwoMatches() = shot(scored(twoMatches, score = 5))
    @Test fun scoredMismatch() = shot(scored(oneMismatch, score = 3))
    @Test fun scoredMismatchDark() = shot(scored(oneMismatch, score = 3), dark = true)
    @Test fun scoredOneFailed() = shot(scored(oneFailed))
    // After a tap on "Your score: 3": the five buttons in place of the line; the transcriptions stay.
    @Test fun scoredChangeScore() = shot(scored(oneMismatch, score = 3).copy(changeScore = true))
    @Test fun scoredPlaybackFailed() = shot(scored(twoMatches).copy(note = "Playback failed."))
    // The attempt of the round before has a score, and its save failed.
    @Test fun listenEarlierFailed() = shot(Screen.Round(word, Phase.Listen), earlier = true)
    @Test fun loadingEarlierFailed() = shot(Screen.Loading("Preparing the item… The first time can take a minute."), earlier = true)
    @Test fun scoredWaiting() = shot(scored(null))
    @Test fun scoredSaveFailed() = shot(scored(null, error = "No connection to the server.", item = word))
    @Test fun empty() = shot(Screen.Empty("No items for the selected labels. Select other labels."))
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
