package app.thaivocab.practice.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thaivocab.practice.Item
import app.thaivocab.practice.audio.Mode

/** One practice round: the item at the top, the result card after the score, the controls at the bottom. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoundView(vm: PracticeActions, r: Screen.Round) {
    val levels by vm.levels.collectAsState()
    val waves = r.waves
    // The playhead of a sound that was stopped stays in the state: it is used only while a sound plays.
    val playhead = r.playhead.takeIf { r.playing != null }
    val legend = if (waves?.me != null) WAVE_LEGEND_HEIGHT else 0.dp
    RoundLayout(
        waveMax = 96.dp + legend, waveMin = 40.dp + legend, modifier = Modifier.fillMaxSize(),
        top = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ItemView(r.item)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    SpeedChip(vm, enabled = !r.recording)
                    ListSwitch(vm, r.item.id)
                }
                // After the score, the result card takes the free space: the waves are a part of the list that scrolls.
                if (r.phase == Phase.Scored && waves != null) {
                    WaveView(waves.thai, waves.me, playhead, Modifier.fillMaxWidth().height(72.dp + legend))
                }
                // resultView is the only reader of the server's answer: nothing is drawn before the score.
                ResultCard(
                    resultView(r), r.score, changeScore = r.changeScore,
                    onChangeScore = vm::changeScore, onScore = vm::score, onRetry = vm::retry,
                )
            }
        },
        wave = {
            if (r.phase != Phase.Scored && waves != null) {
                WaveView(waves.thai, waves.me, playhead, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (r.phase) {
                Phase.Listen -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayButton(vm, r, Mode.THAI, minHeight = 56)
                    // Loads another item. The statistics of the skipped item do not change.
                    OutlinedButton(onClick = vm::next, modifier = Modifier.heightIn(min = 56.dp), enabled = !r.recording) {
                        Text("Skip", fontSize = 16.sp)
                    }
                }
                Phase.Compare -> {
                    PlaybackButtons(vm, r)
                    ScoreButtons(enabled = !r.recording, current = null, onScore = vm::score)
                    Text(
                        "1 = far from the model · 5 = same as the model",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                    )
                }
                Phase.Scored -> {
                    // The record area with the fault line is not drawn in this phase.
                    r.note?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    PlaybackButtons(vm, r)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = vm::again, modifier = Modifier.weight(1f).height(64.dp)) {
                            Text("Again", fontSize = 18.sp)
                        }
                        Button(onClick = vm::next, modifier = Modifier.weight(1f).height(64.dp)) {
                            Text("Next", fontSize = 18.sp)
                        }
                    }
                }
            }
            if (r.phase != Phase.Scored) {
                RecordArea(
                    recording = r.recording, levels = levels, note = r.note,
                    hint = if (r.phase == Phase.Listen) "Hold the button and speak" else "Hold the button to record again",
                    large = r.phase == Phase.Listen,
                    onStart = vm::recordStart, onStop = vm::recordStop,
                )
            }
        }
    }
}

/** Thai text, romanization and English; for a phrase, its words in boxes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemView(item: Item) {
    // A long phrase gets smaller letters. The line height is 1.5 times the letter size, so
    // the marks above and below the Thai letters are not cut.
    val size = when {
        item.thai.length <= 10 -> 44
        item.thai.length <= 24 -> 34
        else -> 28
    }
    Text(
        item.thai, fontSize = size.sp, lineHeight = (size * 1.5f).sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    if (item.romanization.isNotBlank()) {
        Text(item.romanization, fontSize = 20.sp, lineHeight = 28.sp, textAlign = TextAlign.Center)
    }
    if (item.english.isNotBlank()) {
        Text(
            item.english, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    if (item.words.size > 1) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item.words.forEach { word ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Text(word, Modifier.padding(horizontal = 10.dp, vertical = 2.dp), fontSize = 20.sp, lineHeight = 32.sp)
                }
            }
        }
    }
}

/** Shows whether the item is in the pronunciation list. A tap removes it, and a second tap puts it back. */
@Composable
private fun ListSwitch(vm: PracticeActions, itemId: String) {
    val listIds by vm.listIds.collectAsState()
    val inList = itemId in listIds
    FilterChip(
        selected = inList, onClick = { vm.setInList(itemId, !inList) },
        label = { Text(if (inList) "In my list" else "Removed. Tap to put it back") },
        leadingIcon = { Icon(if (inList) Icons.Filled.Check else Icons.Filled.Add, contentDescription = null, Modifier.size(18.dp)) },
    )
}

/** The speed of the Thai recording. A tap selects the next speed. */
@Composable
private fun SpeedChip(vm: PracticeActions, enabled: Boolean) {
    val percent by vm.thaiSpeed.collectAsState()
    FilterChip(
        selected = percent != 100, onClick = vm::nextThaiSpeed, enabled = enabled,
        label = { Text("Thai speed $percent%") },
        leadingIcon = { Icon(Icons.Filled.Speed, contentDescription = null, Modifier.size(18.dp)) },
    )
}

/** The five playback buttons, in two rows. */
@Composable
private fun PlaybackButtons(vm: PracticeActions, r: Screen.Round) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlayButton(vm, r, Mode.THAI)
        PlayButton(vm, r, Mode.ME)
        PlayButton(vm, r, Mode.OVERLAY)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlayButton(vm, r, Mode.THAI_THEN_ME)
        // Shown without function while the word times of the attempt have not arrived from the server.
        PlayButton(vm, r, Mode.WORD_BY_WORD, enabled = r.canWordByWord)
    }
}

/** One playback button. The button of the sound that plays now is filled and shows the stop sign. */
@Composable
private fun RowScope.PlayButton(vm: PracticeActions, r: Screen.Round, mode: Mode, enabled: Boolean = true, minHeight: Int = 52) {
    val playing = r.playing == mode
    val modifier = Modifier.weight(1f).heightIn(min = minHeight.dp)
    val padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    val content: @Composable RowScope.() -> Unit = {
        Icon(
            if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow,
            contentDescription = if (playing) "Stop" else "Play", Modifier.size(20.dp),
        )
        Text(mode.label, Modifier.padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp)
    }
    val active = enabled && !r.recording
    if (playing) Button(onClick = { vm.play(mode) }, modifier, enabled = active, contentPadding = padding, content = content)
    else OutlinedButton(onClick = { vm.play(mode) }, modifier, enabled = active, contentPadding = padding, content = content)
}
