package app.thaivocab.practice.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thaivocab.core.sync.LabelOption
import app.thaivocab.practice.PracticeApi

/** All screens of the practice app. The screen that [PracticeActions.screen] names is drawn. */
@Composable
fun PracticeScreen(vm: PracticeActions) {
    val screen by vm.screen.collectAsState()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().fillMaxSize()) {
            when (val s = screen) {
                Screen.Login -> LoginView(vm)
                is Screen.Stats -> StatsScreen(vm, s)
                is Screen.MyList -> MyListScreen(vm, s)
                else -> {
                    TopBar(vm)
                    UpdateBanner(vm)
                    EarlierFailedLine(vm)
                    when (s) {
                        is Screen.Round -> RoundView(vm, s)
                        is Screen.Loading -> Message {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(Modifier.size(28.dp))
                                Text(s.message)
                            }
                        }
                        is Screen.Empty -> Message { Text(s.message, style = MaterialTheme.typography.bodyLarge) }
                        is Screen.Failed -> Message {
                            Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
                            Button(onClick = vm::retry, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Try again") }
                            if (s.canNext) {
                                OutlinedButton(onClick = vm::next, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Next") }
                            }
                        }
                        else -> {}
                    }
                }
            }
        }
    }
}

/** A screen with text and buttons only, below the top bar. */
@Composable
private fun Message(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun LoginView(vm: PracticeActions) {
    var email by remember { mutableStateOf(vm.email) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Thai Practice", style = MaterialTheme.typography.headlineMedium)
        Text("Log in with the same account as the vocabulary app.")
        OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            enabled = !busy && email.isNotBlank() && password.isNotEmpty(),
            onClick = {
                busy = true; error = null
                vm.signIn(email, password) { busy = false; error = it }
            },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(if (busy) "Logging in…" else "Log in") }
    }
}

/** The label filter, the switch "Phrases only", the button to the statistics screen and the settings button. */
@Composable
private fun TopBar(vm: PracticeActions) {
    val labels by vm.labels.collectAsState()
    val selected by vm.selected.collectAsState()
    val phrasesOnly by vm.phrasesOnly.collectAsState()
    var filterOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    val names = labels.filter { it.value in selected }.map { it.name }

    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { filterOpen = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Icon(Icons.Filled.FilterList, contentDescription = null, Modifier.size(20.dp))
            Text(
                when {
                    selected.isEmpty() -> "All items"
                    names.isEmpty() -> "${selected.size} labels"
                    else -> names.joinToString(", ")
                },
                Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        // The chip keeps its width; a long label text gets shorter (with "…").
        FilterChip(
            selected = phrasesOnly, onClick = { vm.setPhrasesOnly(!phrasesOnly) },
            label = { Text("Phrases only", maxLines = 1, softWrap = false) },
            leadingIcon = if (phrasesOnly) {
                { Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) }
            } else null,
        )
        IconButton(onClick = vm::openStats) { Icon(Icons.Filled.BarChart, contentDescription = "Statistics") }
        IconButton(onClick = { settingsOpen = true }) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
    }
    ListChoice(vm)
    if (filterOpen) LabelDialog(labels, selected, onDone = { filterOpen = false; vm.setLabels(it) })
    if (settingsOpen) SettingsDialog(vm, onClose = { settingsOpen = false })
}

/** The choice between the pronunciation list and the whole vocabulary, and the button that opens the list. */
@Composable
private fun ListChoice(vm: PracticeActions) {
    val listOnly by vm.listOnly.collectAsState()
    val listIds by vm.listIds.collectAsState()
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = listOnly, onClick = { vm.setListOnly(true) },
            label = { Text("My list (${listIds.size})", maxLines = 1, softWrap = false) },
        )
        FilterChip(
            selected = !listOnly, onClick = { vm.setListOnly(false) },
            label = { Text("All vocabulary", maxLines = 1, softWrap = false) },
        )
        TextButton(onClick = vm::openList, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text("Edit list", maxLines = 1, softWrap = false)
        }
    }
}

/** The label filter. The new selection goes to [onDone] when the window closes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabelDialog(labels: List<LabelOption>, selected: Set<String>, onDone: (Set<String>) -> Unit) {
    var choice by remember { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = { onDone(choice) },
        title = { Text("Items from") },
        text = {
            FlowRow(Modifier.verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = choice.isEmpty(), onClick = { choice = emptySet() }, label = { Text("All items") })
                labels.forEach { l ->
                    FilterChip(
                        selected = l.value in choice,
                        onClick = { choice = if (l.value in choice) choice - l.value else choice + l.value },
                        label = { Text(l.name) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(choice) }) { Text("Done") } },
    )
}

/** Which transcription service is switched off, and the log-out button. */
@Composable
private fun SettingsDialog(vm: PracticeActions, onClose: () -> Unit) {
    val off by vm.serviceOff.collectAsState()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Settings") },
        text = {
            Column {
                Text("Transcription service that is switched off", style = MaterialTheme.typography.titleSmall)
                listOf(
                    null to "None (both services run)",
                    PracticeApi.ELEVENLABS to "ElevenLabs",
                    PracticeApi.PAXA to "Paxa",
                ).forEach { (value, text) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = off == value, role = Role.RadioButton, onClick = { vm.setServiceOff(value) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = off == value, onClick = null)
                        Text(text, Modifier.padding(start = 12.dp))
                    }
                }
                Text(
                    "The setting is used from the next recording on.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { onClose(); vm.signOut() }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Log out (${vm.email})")
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

/**
 * The line for an attempt of an earlier round that has a score and is not on the server
 * with that score. "Discard" deletes the attempt on the server and the local recording.
 */
@Composable
private fun EarlierFailedLine(vm: PracticeActions) {
    val failed by vm.earlierFailed.collectAsState()
    if (!failed) return
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("An earlier attempt was not saved.", color = MaterialTheme.colorScheme.onErrorContainer)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::retryEarlier, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try again") }
                OutlinedButton(onClick = vm::discardEarlier, modifier = Modifier.heightIn(min = 48.dp)) { Text("Discard") }
            }
        }
    }
}

/** The banner for a new version of the app, with the install button or the download progress. */
@Composable
private fun UpdateBanner(vm: PracticeActions) {
    val update by vm.update.collectAsState()
    val progress by vm.updateProgress.collectAsState()
    update?.let {
        Card(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("New version ${it.versionName}")
                progress?.let { p -> LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth()) }
                    ?: Button(onClick = vm::installUpdate, modifier = Modifier.heightIn(min = 48.dp)) { Text("Install update") }
            }
        }
    }
}
