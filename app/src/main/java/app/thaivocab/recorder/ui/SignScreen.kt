package app.thaivocab.recorder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thaivocab.recorder.sign.SignPhrase

private val SelectedBlue = Color(0xFF1E88E5)

/**
 * The Sign screen: the photo with a box around each phrase that the server found, and a
 * list of the phrases below. A tap on a box or on a list row selects the phrase or removes
 * the selection. "Save" saves the selected phrases; Back closes the screen without saving.
 * [message]: a short message from the view model, shown above the Save button.
 */
@Composable
fun SignScreen(
    state: SignState,
    onToggle: (Int) -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    message: String? = null,
) {
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                Spacer(Modifier.width(4.dp))
                Text("Choose phrases", style = MaterialTheme.typography.titleLarge)
            }
            HorizontalDivider()

            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                SignPhoto(state, onToggle)

                state.error?.let { error ->
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onRetry) { Text("Try again") }
                    }
                }

                state.phrases.forEachIndexed { i, phrase ->
                    PhraseRow(phrase, selected = i in state.selected, onClick = { onToggle(i) })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }

            HorizontalDivider()
            // A short message, for example when the phrases could not be saved.
            message?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp))
            }
            val n = state.selected.size
            Button(
                onClick = onSave,
                enabled = n > 0,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(56.dp),
            ) {
                Text(if (n == 1) "Save 1 phrase" else "Save $n phrases", fontSize = 18.sp)
            }
        }
    }
}

/**
 * The photo, full width, with the phrase boxes over it, and a progress message while the
 * photo is decoded or the server reads it. Before the photo is decoded: a dark 4:3 area.
 */
@Composable
private fun SignPhoto(state: SignState, onToggle: (Int) -> Unit) {
    val photo = state.photo
    val image = remember(photo) { photo?.asImageBitmap() }
    val phrases = state.phrases
    val toggle by rememberUpdatedState(onToggle)
    val ratio = if (photo != null) photo.width.toFloat() / photo.height else 4f / 3f
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).background(Color.Black)) {
        if (image != null) {
            Image(image, contentDescription = "The photo of the sign", contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize())
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(phrases) {
                    detectTapGestures { offset ->
                        boxAt(phrases, offset.x / size.width, offset.y / size.height)?.let(toggle)
                    }
                }
        ) {
            val line = 2.dp.toPx()
            phrases.forEachIndexed { i, p ->
                val topLeft = Offset(p.box.x * size.width, p.box.y * size.height)
                val boxSize = Size(p.box.w * size.width, p.box.h * size.height)
                if (i in state.selected) {
                    drawRect(SelectedBlue.copy(alpha = 0.25f), topLeft, boxSize)
                    drawRect(SelectedBlue, topLeft, boxSize, style = Stroke(line * 1.5f))
                } else {
                    // A white line with a thin black line outside it: visible on light and dark signs.
                    drawRect(
                        Color.Black, topLeft - Offset(line, line),
                        Size(boxSize.width + 2 * line, boxSize.height + 2 * line), style = Stroke(1.dp.toPx()),
                    )
                    drawRect(Color.White, topLeft, boxSize, style = Stroke(line))
                }
            }
        }
        if (state.reading) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(40.dp))
                Text(if (photo == null) "Opening the photo…" else "Reading the sign…", color = Color.White)
            }
        }
    }
}

/** One phrase in the list: Thai, the English meaning below, and a check box. */
@Composable
private fun PhraseRow(phrase: SignPhrase, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(phrase.thai, fontSize = 22.sp)
            if (phrase.english.isNotEmpty()) {
                Text(phrase.english, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Checkbox(checked = selected, onCheckedChange = { onClick() })
    }
}

/** The index of the smallest box that contains the point (fractions), or null. */
fun boxAt(phrases: List<SignPhrase>, x: Float, y: Float): Int? =
    phrases.withIndex()
        .filter { (_, p) -> x in p.box.x..(p.box.x + p.box.w) && y in p.box.y..(p.box.y + p.box.h) }
        .minByOrNull { (_, p) -> p.box.w * p.box.h }
        ?.index
