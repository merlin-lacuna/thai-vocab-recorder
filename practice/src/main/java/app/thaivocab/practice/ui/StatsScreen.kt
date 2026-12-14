package app.thaivocab.practice.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thaivocab.practice.Attempt
import app.thaivocab.practice.StatRow
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The statistics screen: the list of items, or the attempts of the item in [Screen.Stats.detail]. */
@Composable
fun StatsScreen(vm: PracticeActions, s: Screen.Stats) {
    val detail = s.detail
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = if (detail != null) vm::closeItem else vm::closeStats) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Text(
            if (detail != null) "Attempts" else "Statistics",
            style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 4.dp),
        )
    }
    if (detail != null) AttemptList(vm, detail) else ItemList(vm, s)
}

private fun percent(value: Int?): String = if (value == null) "—" else "$value %"

@Composable
private fun ItemList(vm: PracticeActions, s: Screen.Stats) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        // The summary is drawn after the list has loaded, so "—" always means "no usable attempt".
        if (s.rows != null) item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("ElevenLabs agrees with your score: ${percent(s.elevenlabsAgree)}", style = MaterialTheme.typography.bodyLarge)
                    Text("Paxa agrees with your score: ${percent(s.paxaAgree)}", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Agreement: a match with the score 4 or 5, or a difference with the score 1 or 2. " +
                            "Attempts with the score 3 are not counted.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        s.error?.let { item { ErrorLine(it, vm::retry) } }
        when {
            s.rows == null -> if (s.error == null) item { Waiting("Loading the statistics…") }
            s.rows.isEmpty() -> item {
                Text("No scored attempts yet.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
            }
            else -> {
                item {
                    Text(
                        "Items, the weakest first", Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                items(s.rows, key = { it.itemId }) { row ->
                    ItemRow(row, onClick = { vm.openItem(row) })
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun ItemRow(row: StatRow, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(row.thai, fontSize = 22.sp, lineHeight = 34.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (row.english.isNotBlank()) {
            Text(row.english, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            "${row.attempts} ${if (row.attempts == 1) "attempt" else "attempts"} · average score " +
                String.format(Locale.US, "%.1f", row.avgScore),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Matches: ElevenLabs ${matches(row.elevenlabsMatches, row.elevenlabsChecked)} · " +
                "Paxa ${matches(row.paxaMatches, row.paxaChecked)}",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "4 of 6 (67 %)"; "—" when the service checked no attempt of the item. */
private fun matches(matches: Int, checked: Int): String =
    if (checked == 0) "—" else "$matches of $checked (${Math.round(matches * 100.0 / checked)} %)"

@Composable
private fun AttemptList(vm: PracticeActions, d: Detail) {
    var toDelete by remember { mutableStateOf<Attempt?>(null) }
    var toScore by remember { mutableStateOf<Attempt?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(d.row.thai, fontSize = 28.sp, lineHeight = 42.sp)
                if (d.row.romanization.isNotBlank()) Text(d.row.romanization, style = MaterialTheme.typography.bodyLarge)
                if (d.row.english.isNotBlank()) {
                    Text(d.row.english, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider()
        }
        d.error?.let { item { ErrorLine(it, vm::retry) } }
        when {
            d.attempts == null -> if (d.error == null) item { Waiting("Loading the attempts…") }
            d.attempts.isEmpty() -> item {
                Text("This item has no attempts.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
            }
            else -> items(d.attempts, key = { it.id }) { a ->
                AttemptRow(
                    a, playing = d.playingId == a.id,
                    onPlay = { vm.playAttempt(a) }, onScore = { toScore = a }, onDelete = { toDelete = a },
                )
                HorizontalDivider()
            }
        }
    }
    toDelete?.let { a ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete this attempt?") },
            text = { Text("The attempt of ${dateText(a.createdAt)} is deleted with its recording and its results. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { toDelete = null; vm.deleteAttempt(a) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } },
        )
    }
    toScore?.let { a ->
        AlertDialog(
            onDismissRequest = { toScore = null },
            title = { Text(if (a.score == null) "Score of this attempt" else "Change the score") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Attempt of ${dateText(a.createdAt)}")
                    ScoreButtons(enabled = true, current = a.score, onScore = { toScore = null; vm.setAttemptScore(a, it) }, height = 56)
                    Text(
                        "1 = far from the model · 5 = same as the model",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { toScore = null }) { Text("Cancel") } },
        )
    }
}

/**
 * One attempt. A tap on the row plays the clip while the clip exists. A tap on the score
 * opens the window with the five score buttons. The button on the right deletes the attempt.
 */
@Composable
private fun AttemptRow(a: Attempt, playing: Boolean, onPlay: () -> Unit, onScore: () -> Unit, onDelete: () -> Unit) {
    val hasClip = a.audioPath != null
    Row(
        Modifier.fillMaxWidth().clickable(enabled = hasClip, onClickLabel = "Play the recording", onClick = onPlay)
            .heightIn(min = 64.dp).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The place of the play sign stays empty for an attempt without a clip, so all texts start at the same position.
        Box(Modifier.padding(end = 12.dp).size(28.dp)) {
            if (hasClip) {
                Icon(
                    if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null,
                    Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(dateText(a.createdAt), style = MaterialTheme.typography.bodyLarge)
            // rowMarks gives no mark for an attempt without a score.
            rowMarks(a).forEach { ServiceMark(it.service, it.match, failed = it.match == null) }
            if (!hasClip) {
                Text(
                    "The clip was deleted after 30 days",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedButton(
            onClick = onScore, modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 10.dp),
        ) {
            Text(a.score?.let { "score $it" } ?: "no score")
            Icon(
                Icons.Filled.Edit, contentDescription = if (a.score == null) "Set the score" else "Change the score",
                Modifier.padding(start = 6.dp).size(16.dp),
            )
        }
        IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Delete this attempt") }
    }
}

@Composable
private fun ServiceMark(service: String, match: Boolean?, failed: Boolean) {
    if (match == null && !failed) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$service:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MatchMark(match, failed)
    }
}

@Composable
private fun Waiting(message: String) {
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        Text(message)
    }
}

@Composable
private fun ErrorLine(message: String, onRetry: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try again") }
    }
}

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.US)

/** The date column of the database ("2026-12-12T08:00:00+00:00") as local date and time; the raw text when it cannot be read. */
internal fun dateText(createdAt: String, zone: ZoneId = ZoneId.systemDefault()): String =
    runCatching { OffsetDateTime.parse(createdAt).atZoneSameInstant(zone).format(DATE) }.getOrDefault(createdAt)
