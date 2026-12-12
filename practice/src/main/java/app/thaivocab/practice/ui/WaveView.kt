package app.thaivocab.practice.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.thaivocab.practice.audio.Track
import app.thaivocab.practice.audio.WAVE_BUCKETS
import app.thaivocab.practice.audio.playheadAt

/** The clock of the playhead, in milliseconds: `SystemClock.elapsedRealtime()`. The screenshot tests set a fixed time. */
val LocalPlayClock = staticCompositionLocalOf<() -> Long> { { SystemClock.elapsedRealtime() } }

/** The colour of the recording of the user in the sound wave drawing. The Thai clip has the colour `primary`. */
internal val MeWaveColor = Color(0xFFE65100)

/** Height of the line with the two names below the drawing. */
internal val WAVE_LEGEND_HEIGHT = 24.dp

/**
 * The sound wave drawing. [thai] and [me] are bar heights 0..1 (from `peaks`); a full width
 * has [WAVE_BUCKETS] bars, and both waves start at the left end. Each wave is drawn relative
 * to its own largest bar, so a quiet clip is visible too.
 * With [me]: the Thai bars go up from the centre line and the bars of the user go down from
 * it, and a line with the two names is below the drawing.
 * [playhead]: a vertical line moves through the wave that plays, in step with the sound.
 * The line is not drawn in the silence between two sounds and after the last sound.
 */
@Composable
internal fun WaveView(thai: FloatArray, me: FloatArray?, playhead: Playhead?, modifier: Modifier = Modifier) {
    val thaiColor = MaterialTheme.colorScheme.primary
    val lineColor = MaterialTheme.colorScheme.onSurface
    val axisColor = MaterialTheme.colorScheme.outlineVariant

    val clock = LocalPlayClock.current
    var elapsed by remember(playhead) { mutableLongStateOf(playhead?.let { clock() - it.startedAt } ?: 0L) }
    LaunchedEffect(playhead) {
        val p = playhead ?: return@LaunchedEffect
        val end = p.segments.maxOfOrNull { it.startMs + it.durationMs } ?: 0L
        // One step for each frame of the display, until the end of the last movement.
        while (elapsed < end) {
            withFrameNanos { }
            elapsed = clock() - p.startedAt
        }
    }

    Column(
        modifier.clearAndSetSemantics {
            contentDescription = if (me == null) "Sound wave of the Thai clip" else "Sound waves of the Thai clip and your recording"
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val slot = size.width / WAVE_BUCKETS
            val bar = slot * 0.6f
            val mid = size.height / 2
            if (me == null) {
                // The bars go up and down from the centre line by the same length.
                bars(thai, thaiColor, slot, bar) { h -> val half = h * (mid - bar / 2); mid - half to mid + half }
            } else {
                drawLine(axisColor, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1.dp.toPx())
                val room = mid - bar * 1.5f
                bars(thai, thaiColor, slot, bar) { h -> mid - bar - h * room to mid - bar }
                bars(me, MeWaveColor, slot, bar) { h -> mid + bar to mid + bar + h * room }
            }
            // `elapsed` is read here only, so a new value draws again and does not compose again.
            val at = playhead?.let { playheadAt(it.segments, elapsed) }
            if (at != null) {
                val x = (at.fraction * size.width).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                // With two waves, the line is on the half of the wave that plays.
                val top = if (me != null && at.track == Track.ME) mid else 0f
                val bottom = if (me != null && at.track == Track.THAI) mid else size.height
                drawLine(lineColor, Offset(x, top), Offset(x, bottom), strokeWidth = 2.dp.toPx())
            }
        }
        if (me != null) {
            Row(
                Modifier.height(WAVE_LEGEND_HEIGHT), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LegendDot(thaiColor)
                Text("Thai", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LegendDot(MeWaveColor, Modifier.padding(start = 12.dp))
                Text("Me", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(10.dp).background(color, CircleShape))
}

/**
 * One wave: a vertical bar with round ends for each value of [peaks], relative to the largest
 * value. [span] gives the top and the bottom of a bar for a height 0..1.
 */
private fun DrawScope.bars(peaks: FloatArray, color: Color, slot: Float, bar: Float, span: (Float) -> Pair<Float, Float>) {
    val largest = peaks.maxOrNull()?.takeIf { it > 0f } ?: 1f
    for ((i, p) in peaks.withIndex()) {
        val (top, bottom) = span(p / largest)
        val x = i * slot + slot / 2
        drawLine(color, Offset(x, top), Offset(x, bottom), strokeWidth = bar, cap = StrokeCap.Round)
    }
}

/**
 * The parts of a round from top to bottom: [top] (the item, can scroll), [wave] and [bottom]
 * (the buttons). [bottom] and [top] get their height first. [wave] gets the height that is
 * left, at most [waveMax], in the centre of the free space. With less than [waveMin] left,
 * [wave] is not drawn. So the wave never moves a button off the screen.
 */
@Composable
internal fun RoundLayout(
    waveMax: Dp, waveMin: Dp, modifier: Modifier = Modifier,
    top: @Composable () -> Unit, wave: @Composable () -> Unit, bottom: @Composable () -> Unit,
) {
    Layout(contents = listOf(top, wave, bottom), modifier = modifier) { (tops, waves, bottoms), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val b = bottoms.firstOrNull()?.measure(loose)
        val left = (constraints.maxHeight - (b?.height ?: 0)).coerceAtLeast(0)
        val t = tops.firstOrNull()?.measure(loose.copy(maxHeight = left))
        val free = left - (t?.height ?: 0)
        val w = waves.firstOrNull()?.takeIf { free >= waveMin.roundToPx() }?.let {
            val h = minOf(free, waveMax.roundToPx())
            it.measure(constraints.copy(minHeight = h, maxHeight = h))
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            t?.place(0, 0)
            w?.place(0, (t?.height ?: 0) + (free - w.height) / 2)
            b?.place(0, constraints.maxHeight - b.height)
        }
    }
}
