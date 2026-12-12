package app.thaivocab.practice.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

/** Green for a match and red for a difference, with enough contrast on a light and on a dark background. */
@Composable
internal fun matchColor(match: Boolean): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when {
        match && dark -> Color(0xFF81C784)
        match -> Color(0xFF1B5E20)
        dark -> Color(0xFFEF9A9A)
        else -> Color(0xFFB71C1C)
    }
}

/**
 * The mark of one service: a sign, a colour and a word ("match", "different" or "error").
 * Nothing is drawn for a service without a match value and without an error.
 */
@Composable
internal fun MatchMark(match: Boolean?, failed: Boolean) {
    if (match == null && !failed) return
    val color = if (match != null) matchColor(match) else MaterialTheme.colorScheme.error
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Icon(
            when (match) { true -> Icons.Filled.Check; false -> Icons.Filled.Close; null -> Icons.Filled.Warning },
            contentDescription = null, Modifier.size(18.dp), tint = color,
        )
        Text(
            when (match) { true -> "match"; false -> "different"; null -> "error" },
            color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** The part of the practice screen below the item after the score. [view] comes from [resultView]. */
@Composable
internal fun ResultCard(view: ResultView, score: Int?, onRetry: () -> Unit) {
    if (view == ResultView.Hidden) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Your score: $score", style = MaterialTheme.typography.titleMedium)
            when (view) {
                ResultView.Hidden -> {}
                ResultView.Waiting -> Row(
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Waiting for the transcriptions…")
                }
                is ResultView.Failed -> ErrorWithRetry(view.message, onRetry)
                is ResultView.Shown -> {
                    view.lines.forEach { HeardView(it) }
                    view.explanation?.let {
                        HorizontalDivider()
                        Text(it, style = MaterialTheme.typography.bodyLarge)
                    }
                    view.error?.let { ErrorWithRetry(it, onRetry) }
                }
            }
        }
    }
}

@Composable
private fun ErrorWithRetry(message: String, onRetry: () -> Unit) {
    Text(message, color = MaterialTheme.colorScheme.error)
    OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try again") }
}

/** One service: "<service> heard:" with the mark, then the text; or the error text of a failed service. */
@Composable
private fun HeardView(line: HeardLine) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (line.error != null && line.text == null) "${line.service} failed:" else "${line.service} heard:",
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MatchMark(line.match, failed = line.error != null)
        }
        line.text?.let { Text(it.ifBlank { "(no text)" }, fontSize = 24.sp, lineHeight = 38.sp) }
        line.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }
}

/**
 * The record button with one line above it. The line shows the loudness bars while the
 * recorder runs; otherwise [note] (a fault of the last recording) or [hint].
 */
@Composable
internal fun RecordArea(
    recording: Boolean, levels: List<Float>, note: String?, hint: String, large: Boolean,
    onStart: () -> Unit, onStop: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().heightIn(min = 32.dp), contentAlignment = Alignment.Center) {
        when {
            recording -> Waveform(levels, Modifier.fillMaxWidth().height(32.dp))
            note != null -> Text(
                note, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            )
            else -> Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    RecordButton(recording, if (large) 132 else 96, onStart, onStop)
}

/** Press and hold to record; release to end the recording. The gesture is the same as in the recorder app. */
@Composable
private fun RecordButton(recording: Boolean, sizeDp: Int, onStart: () -> Unit, onStop: () -> Unit) {
    val view = LocalView.current
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnStop by rememberUpdatedState(onStop)

    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(recording) {
        if (recording) {
            val startedAt = System.currentTimeMillis()
            while (true) {
                elapsed = System.currentTimeMillis() - startedAt
                delay(100)
            }
        } else {
            elapsed = 0
        }
    }

    Box(
        Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(if (recording) Color(0xFFB71C1C) else Color(0xFFD32F2F))
            .semantics { contentDescription = "Hold to record"; role = Role.Button }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    currentOnStart()
                    tryAwaitRelease()
                    currentOnStop()
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Mic, contentDescription = null, Modifier.size((sizeDp * 0.36f).dp), tint = Color.White)
            Text(
                if (recording) String.format(Locale.US, "%.1f s", elapsed / 1000.0) else "Hold",
                color = Color.White, fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Bars for the loudness of the microphone, the newest on the right, as in the recorder app. */
@Composable
private fun Waveform(levels: List<Float>, modifier: Modifier = Modifier) {
    val loud = Color(0xFFD32F2F)
    val quiet = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        val slots = 60
        val gap = size.width / slots
        val barWidth = gap * 0.55f
        val mid = size.height / 2
        for (i in 0 until slots) {
            val level = levels.getOrNull(levels.size - slots + i) ?: 0f
            // The square root makes quiet speech visible. A bar is never shorter than its width.
            val h = maxOf(barWidth, kotlin.math.sqrt(level) * size.height)
            val x = i * gap + gap / 2
            drawLine(
                color = if (level > 0.02f) loud else quiet,
                start = Offset(x, mid - h / 2), end = Offset(x, mid + h / 2),
                strokeWidth = barWidth, cap = StrokeCap.Round,
            )
        }
    }
}
