package dev.glasscut.app

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The loudness of [fromMs]..[toMs] of a file, drawn as bars up from the bottom. */
@Composable
fun Waveform(uri: String, fromMs: Long, toMs: Long, modifier: Modifier, colour: Color = Color(0xFF222222)) {
    val context = LocalContext.current
    val levels by produceState(emptyList<Int>(), uri) {
        value = withContext(Dispatchers.IO) { waveform(context, uri) }
    }
    if (levels.isEmpty()) return
    Canvas(modifier.testTag("wave")) {
        val bars = (size.width / 3.dp.toPx()).toInt().coerceIn(1, 600)
        val loudest = levels.maxOrNull()?.coerceAtLeast(1) ?: 1
        for (i in 0 until bars) {
            val ms = fromMs + (toMs - fromMs) * i / bars
            val level = levels.getOrNull((ms / 50).toInt()) ?: 0
            val tall = size.height * level / loudest
            val x = size.width * (i + 0.5f) / bars
            drawLine(colour, Offset(x, size.height), Offset(x, size.height - tall), 1.5.dp.toPx())
        }
    }
}

/** An item on a timeline row: slide it to move it; when chosen, pull its edges to trim it. */
@Composable
fun Block(
    id: Long,
    tag: String,
    label: String,
    startMs: Long,
    durationMs: Long,
    chosen: Boolean,
    dpPerMs: Float,
    pxPerMs: Float,
    origin: Dp,
    top: Dp,
    height: Dp,
    onMove: (Long) -> Unit,
    onTrim: (Long, Long) -> Unit,
    onClick: () -> Unit,
    wave: Pair<String, Long>? = null,
) {
    var moved by remember(id) { mutableStateOf(0f) }
    var head by remember(id) { mutableStateOf(0f) }
    var tail by remember(id) { mutableStateOf(0f) }
    val move by rememberUpdatedState(onMove)
    val trim by rememberUpdatedState(onTrim)
    val scale by rememberUpdatedState(pxPerMs)
    val start by rememberUpdatedState(startMs)
    val length by rememberUpdatedState(durationMs)
    // The distance a finger travels before a drag counts is part of the drag.
    val slop = LocalViewConfiguration.current.touchSlop
    val selected by rememberUpdatedState(chosen)
    val width = (dpPerMs * durationMs).dp.coerceAtLeast(if (chosen) 48.dp else 24.dp)
    Box(
        Modifier
            .offset(x = origin + (dpPerMs * startMs).dp, y = top)
            .offset { IntOffset((moved + head).toInt(), 0) }
            .wrapContentWidth(Alignment.Start, unbounded = true)
            .width(width).height(height)
            .clip(RoundedCornerShape(4.dp))
            .background(if (chosen) Color(0xFFDDDDDD) else Color(0xFF8A8A8A))
            // One detector for moving and trimming: separate handle buttons would grow to a finger's
            // width and take drags from the middle of a short item.
            .pointerInput(id) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val edge = minOf(16.dp.toPx(), size.width / 4f)
                    val part = when {
                        !selected -> 0
                        down.position.x < edge -> -1
                        down.position.x > size.width - edge -> 1
                        else -> 0
                    }
                    var total = 0f
                    val first = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume()
                        total = over + slop * kotlin.math.sign(over)
                    } ?: return@awaitEachGesture
                    fun show() = when (part) { -1 -> head = total; 1 -> tail = total; else -> moved = total }
                    show()
                    val done = horizontalDrag(first.id) {
                        total += it.positionChange().x
                        it.consume()
                        show()
                    }
                    if (done) when (part) {
                        -1 -> {
                            val by = (total / scale).toLong().coerceAtMost(length - Timeline.MIN_MS)
                            trim(start + by, length - by)
                        }
                        1 -> trim(start, length + (total / scale).toLong())
                        else -> move(start + (total / scale).toLong())
                    }
                    moved = 0f; head = 0f; tail = 0f
                }
            }
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Low in the block and faint, so the name stays readable.
        if (wave != null) Waveform(
            wave.first, wave.second, wave.second + durationMs,
            Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.45f), Color(0x99222222),
        )
        Text(label, Modifier.padding(horizontal = if (chosen) 14.dp else 4.dp), color = Color.Black, fontSize = 10.sp, maxLines = 1)
        if (chosen) listOf(true, false).forEach { left ->
            Box(
                Modifier
                    .align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                    .width(12.dp).fillMaxHeight().background(Color.White)
                    .testTag("$tag-${if (left) "left" else "right"}"),
            )
        }
    }
}

/** Height of one row of items when there are several, and of the whole stack. */
val ROW: Dp = 20.dp
fun stackHeight(rows: Int, least: Dp = 36.dp): Dp = (ROW * rows + 16.dp).coerceIn(least, 76.dp)

/** Rows stacked and scrollable when there are more than fit. */
@Composable
fun Stack(rows: Int, height: Dp, content: @Composable BoxScope.() -> Unit) {
    val scroll = rememberScrollState()
    val tall = (ROW * rows + 16.dp).coerceAtLeast(height)
    // Only scrolls when there is more than fits, so a plain row takes drags as it is.
    Box(Modifier.fillMaxWidth().height(height).then(if (tall > height) Modifier.verticalScroll(scroll) else Modifier)) {
        Box(Modifier.fillMaxWidth().height(tall), content = content)
    }
}
