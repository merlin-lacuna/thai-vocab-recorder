package app.thaivocab.practice.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import app.thaivocab.practice.Word
import app.thaivocab.practice.search
import app.thaivocab.practice.thaiKey

/**
 * The pronunciation list: its words at the top, and below them the words of the vocabulary
 * that are not in it, each with an "Add" button. The text field filters both parts, and its
 * own "Add" button adds the typed text, also when the vocabulary does not have it. A tap on
 * a word of the list opens a window to practise, change or remove it.
 */
@Composable
fun MyListScreen(vm: PracticeActions, s: Screen.MyList) {
    var text by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Word?>(null) }
    val inList = remember(s.words) { s.words.orEmpty().map { thaiKey(it.thai) }.toSet() }
    val mine = remember(s.words, text) { search(s.words.orEmpty(), text) }
    val others = remember(s.words, s.vocabulary, text) { search(s.vocabulary.orEmpty(), text).filter { thaiKey(it.thai) !in inList } }
    val typed = text.trim()

    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = vm::closeList) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        Text("My pronunciation list", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 4.dp))
    }
    OutlinedTextField(
        text, { text = it }, label = { Text("Type a word or phrase, Thai or English") }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
    if (s.adding != null) {
        Text("Adding ${s.adding}…", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    } else if (typed.isNotEmpty() && s.words != null && (thaiKey(typed).isEmpty() || thaiKey(typed) !in inList)) {
        Button(
            onClick = { vm.addText(typed); text = "" },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).heightIn(min = 48.dp),
        ) { Text("Add “$typed”", maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        s.error?.let { message ->
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(message, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = vm::retry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Load again") }
                }
            }
        }
        if (s.words == null) {
            if (s.error == null) line("Loading the list…")
            return@LazyColumn
        }
        title("In my list (${s.words.size})")
        if (s.words.isEmpty()) line("The list is empty. Add words that are difficult to pronounce.")
        else if (mine.isEmpty()) line("No word of the list fits the search.")
        items(mine, key = { it.id }) { word ->
            WordRow(word, onClick = { open = word }) {}
        }
        title("Add from my vocabulary")
        if (s.vocabulary == null) { if (s.error == null) line("Loading the vocabulary…") }
        else if (others.isEmpty()) line("No other word fits the search.")
        items(others, key = { it.id }) { word ->
            WordRow(word, onClick = null) {
                OutlinedButton(enabled = s.adding == null, onClick = { vm.addFromVocabulary(word) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add") }
            }
        }
    }
    open?.let { word -> WordDialog(vm, word, onClose = { open = null }) }
}

/** The window for one entry of the list: change its texts, practise it, or remove it. */
@Composable
fun WordDialog(vm: PracticeActions, word: Word, onClose: () -> Unit) {
    var thai by remember { mutableStateOf(word.thai) }
    var romanization by remember { mutableStateOf(word.romanization) }
    var english by remember { mutableStateOf(word.english) }
    var note by remember { mutableStateOf(word.note) }
    val new = Word(word.id, thai.trim(), romanization.trim(), english.trim(), note.trim())
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Word in my list") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(thai, { thai = it }, label = { Text("Thai") })
                OutlinedTextField(romanization, { romanization = it }, label = { Text("Romanization") })
                OutlinedTextField(english, { english = it }, label = { Text("English") })
                OutlinedTextField(note, { note = it }, label = { Text("Note, for example similar words") })
                Text(
                    "Changes and \"Remove\" apply to this list only. Your vocabulary and the scores stay as they are.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            if (new != word) TextButton(enabled = thai.isNotBlank(), onClick = { onClose(); vm.editWord(word, new) }) { Text("Save") }
            else TextButton(onClick = { onClose(); vm.practise(word.id) }) { Text("Practise") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClose) { Text("Cancel") }
                TextButton(onClick = { onClose(); vm.setInList(word.id, false) }) { Text("Remove") }
            }
        },
    )
}

private fun LazyListScope.title(text: String) = item {
    Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium)
}

private fun LazyListScope.line(text: String) = item {
    Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun WordRow(word: Word, onClick: (() -> Unit)?, button: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = onClick != null) { onClick?.invoke() }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(word.thai, fontSize = 22.sp, lineHeight = 34.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (word.english.isNotBlank()) {
                Text(
                    word.english, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (word.note.isNotBlank()) Text(word.note, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        button()
    }
    HorizontalDivider()
}
