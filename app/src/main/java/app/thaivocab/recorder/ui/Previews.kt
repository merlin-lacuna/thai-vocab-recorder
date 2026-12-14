package app.thaivocab.recorder.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.thaivocab.core.data.CaptureContext
import app.thaivocab.core.data.Transcription
import app.thaivocab.core.data.VocabEntry

/**
 * Sample data and preview functions. Android Studio shows these screens in the
 * editor (split view, "Preview" tab); the screenshot tests in app/src/test use them too.
 */
object SampleData {
    private const val NOW = 1_762_000_000_000L
    private const val MIN = 60_000L

    private fun entry(
        id: String,
        thai: String?,
        alternatives: List<String> = emptyList(),
        notes: String? = null,
        minutesAgo: Long,
        transcription: Transcription = Transcription.DONE,
        dirty: Boolean = false,
        audio: Boolean = true,
        context: CaptureContext = CaptureContext.FIELD,
    ) = VocabEntry(
        id = id, thai = thai, alternatives = alternatives, notes = notes,
        audioFile = if (audio) "/sample/$id.wav" else null,
        capturedAt = NOW - minutesAgo * MIN, updatedAt = NOW - minutesAgo * MIN,
        transcription = transcription, dirty = dirty, audioUploaded = !dirty, deleted = false,
        context = context,
    )

    val entries = listOf(
        entry("1", null, minutesAgo = 0, transcription = Transcription.PENDING, dirty = true),
        entry("2", "ตลาดน้ำ", listOf("ตลาด น้ำ", "ตลาดนัด"), notes = "floating market – boat driver", minutesAgo = 4, dirty = true),
        entry("3", "ขอบคุณครับ", minutesAgo = 35, context = CaptureContext.LINGPING)
            .copy(romanization = "kɔ̀ɔp-kun kráp", english = "thank you", nativeAudioFile = "/sample/native_3.wav"),
        entry("4", null, minutesAgo = 80, transcription = Transcription.FAILED)
            .copy(transcriptionError = "online: no match; on-device: Thai not downloaded"),
        entry("5", "ห้ามจอดรถ", notes = "sign on the gate", minutesAgo = 120, transcription = Transcription.MANUAL, audio = false),
        entry("6", "อร่อยมาก", listOf("อร่อย มาก"), minutesAgo = 300, context = CaptureContext.KRU_BOOM),
    )

    /** A word saved from a photo of a sign. The picture file does not exist here: the frame is empty. */
    val signEntry = entry("7", "ร้านกาแฟสด", minutesAgo = 1, transcription = Transcription.MANUAL, audio = false)
        .copy(source = "phone_sign", imageFile = "/sample/sign.png", romanization = "ráan-gaa-fae sòt", english = "fresh coffee shop")
}

@Preview(name = "List", showBackground = true, heightDp = 780, widthDp = 412)
@Composable
fun PreviewList() = ThaiVocabTheme(darkTheme = false) {
    MainContent(
        entries = SampleData.entries, recording = null, message = null, connected = true, syncError = null,
        playingId = "2", playProgress = { 0.6f }, updateBuild = 21,
    )
}

@Preview(name = "List – dark", showBackground = true, heightDp = 780, widthDp = 412)
@Composable
fun PreviewListDark() = ThaiVocabTheme(darkTheme = true) {
    MainContent(entries = SampleData.entries, recording = null, message = null, connected = true, syncError = null)
}

@Preview(name = "Recording", showBackground = true, heightDp = 780, widthDp = 412)
@Composable
fun PreviewRecording() = ThaiVocabTheme(darkTheme = false) {
    MainContent(
        entries = SampleData.entries.drop(1), recording = Clip.THAI, message = null, connected = true, syncError = null,
        captureContext = CaptureContext.KRU_AE,
        nativeMode = true,
        levels = List(60) { i -> if (i < 15) 0f else (0.05f + 0.6f * kotlin.math.abs(kotlin.math.sin(i / 3.0)).toFloat()) },
        playingId = null,
    )
}

@Preview(name = "First start", showBackground = true, heightDp = 780, widthDp = 412)
@Composable
fun PreviewEmpty() = ThaiVocabTheme(darkTheme = false) {
    MainContent(
        entries = emptyList(), recording = null, message = "Hold the button while you speak",
        connected = false, syncError = null,
    )
}

@Preview(name = "Edit dialog", showBackground = true, widthDp = 412)
@Composable
fun PreviewEditDialog() = ThaiVocabTheme(darkTheme = false) {
    EditDialog(entry = SampleData.entries[1], onDismiss = {}, onSave = { _, _, _ -> }, onDelete = {}, onPlay = {})
}

@Preview(name = "Draft: Thai and English recorded", showBackground = true, heightDp = 780, widthDp = 412)
@Composable
fun PreviewDraft() = ThaiVocabTheme(darkTheme = false) {
    MainContent(
        entries = SampleData.entries, recording = null, message = null, connected = true, syncError = null,
        draft = Draft("d", thaiFile = "/sample/d.wav", englishFile = "/sample/d-en.wav", native = false),
    )
}

@Preview(name = "Search open", showBackground = true, heightDp = 780, widthDp = 412)
@Composable
fun PreviewSearch() = ThaiVocabTheme(darkTheme = false) {
    MainContent(
        entries = SampleData.entries, recording = null, message = null, connected = true, syncError = null,
        searchOpen = true, query = "", labelFilter = CaptureContext.KRU_BOOM.id,
        draft = Draft("d", thaiFile = "/sample/d.wav", englishFile = null, native = false),
    )
}

@Preview(name = "Photo mode", showBackground = true, heightDp = 780, widthDp = 412)
@Composable
fun PreviewPhotoMode() = ThaiVocabTheme(darkTheme = false) {
    MainContent(
        entries = listOf(SampleData.signEntry) + SampleData.entries.drop(1),
        recording = null, message = null, connected = true, syncError = null,
        photoMode = true,
        // An unsent recording: Photo mode shows a line about it.
        draft = Draft("d", thaiFile = "/sample/d.wav", englishFile = null, native = false),
    )
}
