package dev.glasscut.app

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val TRACK = 36.dp
private val MAIN = 56.dp
private val GAP = 4.dp

/** Dp of timeline for one second at 1x zoom. */
private const val SECOND = 48f

/**
 * The timeline as VN lays it out: music, subtitle, sticker and video tracks with their add
 * buttons before the start, sliding under a playhead fixed in the middle.
 */
@Composable
fun Tracks(
    vm: EditorViewModel,
    zoom: Float,
    seek: (Long) -> Unit,
    onZoom: (Float) -> Unit,
    pick: () -> Unit,
    open: (String) -> Unit,
    onSelect: () -> Unit,
) {
    val timeline = vm.timeline
    val density = LocalDensity.current
    val total = timeline.durationMs.coerceAtLeast(1)
    // Capped so a long video at full zoom still fits in one layout.
    val dpPerMs = (SECOND * zoom / 1000f).coerceAtMost(60_000f / total)
    val pxPerMs = with(density) { dpPerMs.dp.toPx() }
    val layerRows = lanes(timeline.layers.map { Span(it.id, it.startMs, it.durationMs, it.track) })
    val soundRows = lanes(timeline.sounds.map { Span(it.id, it.startMs, it.durationMs, it.track) })
    val textRows = lanes(timeline.titles.map { Span(it.id, it.startMs, it.durationMs, it.track) })
    val adjustRows = lanes(timeline.adjustments.map { Span(it.id, it.startMs, it.durationMs, it.track) })
    fun count(rows: Map<Long, Int>) = (rows.values.maxOrNull() ?: -1) + 1
    val soundHeight = stackHeight(count(soundRows), TRACK)
    val textHeight = stackHeight(count(textRows), TRACK)
    val layerHeight = stackHeight(count(layerRows), TRACK)
    val adjustHeight = if (timeline.adjustments.isEmpty()) 0.dp else ROW * count(adjustRows).coerceAtMost(2) + GAP
    val currentPx by rememberUpdatedState(pxPerMs)
    val currentSeek by rememberUpdatedState(seek)
    val currentZoom by rememberUpdatedState(onZoom)

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(soundHeight + textHeight + layerHeight + adjustHeight + MAIN + 24.dp + 16.dp + GAP * 5)
            .clipToBounds()
            // Slide to move through the video, pinch to zoom.
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, factor, _ ->
                    if (factor != 1f) currentZoom(factor)
                    if (pan.x != 0f) {
                        currentSeek((vm.playheadMs - (pan.x / currentPx).toLong()).coerceIn(0, vm.timeline.durationMs))
                    }
                }
            }
            .testTag("scrub")
            .semantics { setProgress { currentSeek(it.toLong()); true } },
    ) {
        val middle = maxWidth / 2
        val start = middle - (dpPerMs * vm.playheadMs).dp
        val length = (dpPerMs * total).dp

        /** A row's add button, sitting just before the start of the video. */
        @Composable
        fun Lead(tag: String, icon: ImageVector, label: String, height: Dp, onClick: () -> Unit) = Box(
            Modifier.offset(x = start - 40.dp).size(40.dp, height).clickable(onClick = onClick).testTag(tag),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, Modifier.size(24.dp), tint = Color(0xFFB0B0B0)) }

        @Composable
        fun Empty(text: String, onClick: () -> Unit) = Box(
            Modifier.offset(x = start).width(maxWidth).height(TRACK).clip(RoundedCornerShape(6.dp))
                .background(Color.White.copy(alpha = 0.08f)).clickable(onClick = onClick),
            contentAlignment = Alignment.CenterStart,
        ) { Text(text, Modifier.padding(start = 12.dp), color = Color(0xFF8A8A8A), fontSize = 12.sp) }

        Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
            Box(Modifier.fillMaxWidth().height(soundHeight)) {
                Lead("music", Icons.Filled.MusicNote, "Music", TRACK) { open("music") }
                if (timeline.music == null && timeline.sounds.isEmpty()) Empty("Tap to add music") { open("music") }
                timeline.music?.let { music ->
                    Box(
                        Modifier.offset(x = start).wide(length).height(TRACK).clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF555555)).clickable { open("music") }.testTag("musicBar"),
                    ) {
                        Waveform(music, timeline.musicFromMs, timeline.musicFromMs + total, Modifier.matchParentSize(), Color(0xFF999999))
                        Text("Music", Modifier.padding(start = 8.dp, top = 2.dp), fontSize = 11.sp)
                    }
                }
                Stack(count(soundRows), soundHeight) {
                    timeline.sounds.forEachIndexed { i, sound ->
                        key(sound.id) {
                            Block(
                                sound.id, "sound$i", sound.name, sound.startMs, sound.durationMs, vm.soundId == sound.id,
                                dpPerMs, pxPerMs, start, 16.dp + ROW * (soundRows[sound.id] ?: 0), ROW - 1.dp,
                                onMove = { vm.soundId = sound.id; vm.moveItem(sound.id, it, sound.durationMs) },
                                onTrim = { from, len -> vm.trimItem(sound.id, from, len, sound.startMs) },
                                onClick = { vm.soundId = sound.id; open("music") },
                                wave = sound.uri to sound.fromMs,
                            )
                        }
                    }
                }
                if (timeline.beats.isNotEmpty()) {
                    Canvas(Modifier.offset(x = start).wide(length).height(TRACK).testTag("beats")) {
                        timeline.beats.forEach {
                            drawCircle(Color.White, 3.dp.toPx(), Offset(it * currentPx, size.height - 6.dp.toPx()))
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(textHeight)) {
                Lead("text", Icons.Filled.TextFields, "Text", TRACK) { open("text") }
                if (timeline.clips.none { it.text.isNotBlank() } && timeline.titles.isEmpty()) Empty("Tap to add subtitle") { open("text") }
                timeline.clips.forEachIndexed { i, clip ->
                    if (clip.text.isNotBlank()) Box(
                        Modifier.offset(x = start + (dpPerMs * timeline.startOf(i)).dp)
                            .wide((dpPerMs * clip.durationMs).dp).height(TRACK).clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF6A6A6A)).clickable { vm.select(clip.id); onSelect(); open("text") },
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(clip.text, Modifier.padding(horizontal = 8.dp), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                // Texts with their own timing, drawn in the lower half so captions stay readable.
                Stack(count(textRows), textHeight) {
                    timeline.titles.forEachIndexed { i, title ->
                        key(title.id) {
                            Block(
                                title.id, "titleBar$i", title.text, title.startMs, title.durationMs, vm.titleId == title.id,
                                dpPerMs, pxPerMs, start, 16.dp + ROW * (textRows[title.id] ?: 0), ROW - 1.dp,
                                onMove = { vm.titleId = title.id; vm.moveItem(title.id, it, title.durationMs) },
                                onTrim = { from, len -> vm.trimItem(title.id, from, len, title.startMs) },
                                onClick = { vm.titleId = title.id; open("text") },
                            )
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(layerHeight)) {
                Lead("layers", Icons.Filled.Collections, "Sticker or overlay", TRACK) { open("layers") }
                if (timeline.layers.isEmpty()) Empty("Tap to add sticker / Overlay") { open("layers") }
                else Stack(count(layerRows), layerHeight) {
                    timeline.layers.forEachIndexed { i, layer ->
                        key(layer.id) {
                            val name = when {
                                layer.uri.startsWith("sticker:") -> layer.uri.removePrefix("sticker:")
                                layer.isVideo -> "Video"
                                else -> "Photo"
                            }
                            Block(
                                layer.id, "layer$i", name, layer.startMs, layer.durationMs, vm.layerId == layer.id,
                                dpPerMs, pxPerMs, start, 2.dp + ROW * (layerRows[layer.id] ?: 0), ROW - 1.dp,
                                onMove = { vm.layerId = layer.id; vm.moveItem(layer.id, it, layer.durationMs) },
                                onTrim = { from, len -> vm.trimItem(layer.id, from, len, layer.startMs) },
                                onClick = { vm.layerId = layer.id; open("layers") },
                            )
                        }
                    }
                }
            }
            if (timeline.adjustments.isNotEmpty()) Box(Modifier.fillMaxWidth().height(adjustHeight - GAP)) {
                timeline.adjustments.forEachIndexed { i, a ->
                    key(a.id) {
                        Block(
                            a.id, "adjustBar$i", "Adjustment", a.startMs, a.durationMs, vm.adjustmentId == a.id,
                            dpPerMs, pxPerMs, start, ROW * (adjustRows[a.id] ?: 0).coerceAtMost(1), ROW - 1.dp,
                            onMove = { vm.adjustmentId = a.id; vm.moveItem(a.id, it, a.durationMs) },
                            onTrim = { from, len -> vm.trimItem(a.id, from, len, a.startMs) },
                            onClick = { vm.adjustmentId = a.id; open("look") },
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(MAIN)) {
                Box(
                    Modifier.offset(x = start - 112.dp).size(64.dp, MAIN).border(1.dp, Color(0xFF555555), RoundedCornerShape(6.dp))
                        .clickable(onClick = vm::cover).testTag("cover"),
                    contentAlignment = Alignment.Center,
                ) { Text("Cover", fontSize = 12.sp) }
                Lead("add", Icons.Filled.Movie, "Add video", MAIN, pick)
                timeline.clips.forEachIndexed { i, clip ->
                    key(clip.id) {
                        val selected = clip.id == vm.selectedId
                        ClipTile(
                            clip, selected, "clip$i", (dpPerMs * clip.durationMs).dp,
                            Modifier.offset(x = start + (dpPerMs * timeline.startOf(i)).dp).zIndex(if (selected) 1f else 0f),
                            onDrag = { startBy, endBy -> vm.drag(clip.id, startBy, endBy) },
                            onMove = { by -> vm.moveTo(clip.id, i + by) },
                        ) {
                            vm.select(clip.id)
                            onSelect()
                        }
                    }
                }
                // The button on each cut, where a transition is chosen.
                for (i in 1 until timeline.clips.size) {
                    val clip = timeline.clips[i]
                    Box(
                        Modifier.offset(x = start + (dpPerMs * timeline.startOf(i)).dp - 11.dp).zIndex(2f)
                            .size(22.dp, 20.dp).clip(RoundedCornerShape(4.dp))
                            .background(if (clip.transition == "none") Color(0xFFDDDDDD) else Color.White)
                            .border(1.dp, Color.Black, RoundedCornerShape(4.dp))
                            .clickable { vm.cutId = clip.id; open("transition") }.testTag("cut$i"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (clip.transition == "none") Icons.Filled.Add else Icons.Filled.SwapHoriz,
                            "Transition", Modifier.size(16.dp), tint = Color.Black,
                        )
                    }
                }
                Box(
                    Modifier.offset(x = start + length + 8.dp).size(MAIN).clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.12f)).clickable(onClick = pick).testTag("addEnd"),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Add, "Add video") }
            }
            Box(Modifier.fillMaxWidth().height(24.dp)) {
                val silent = timeline.clips.isNotEmpty() && timeline.clips.all { it.muted }
                Lead("muteAll", if (silent) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    "Mute all", 24.dp, vm::muteAll)
                Box(Modifier.offset(x = start).wide(length).height(24.dp).background(Color.White.copy(alpha = 0.06f)))
            }
            // Time marks, far enough apart to read.
            Box(Modifier.fillMaxWidth().height(16.dp)) {
                val step = listOf(1, 2, 4, 5, 10, 30, 60, 300).first { it * 1000 * dpPerMs >= 44 || it == 300 }
                val from = ((vm.playheadMs - middle.value / dpPerMs) / 1000 / step).toInt().coerceAtLeast(0)
                val to = ((vm.playheadMs + middle.value / dpPerMs) / 1000 / step).toInt().coerceAtMost((total / 1000 / step).toInt())
                for (n in from..to) {
                    Text("${n * step}s", Modifier.offset(x = start + (dpPerMs * n * step * 1000).dp), color = Color(0xFF8A8A8A), fontSize = 10.sp)
                }
            }
        }
        Box(Modifier.offset(x = middle - 1.dp).width(2.dp).fillMaxHeight().background(Color.White))
    }
}

/** A width that may run past the edge of the screen without being squeezed or recentred. */
private fun Modifier.wide(width: Dp) = wrapContentWidth(Alignment.Start, unbounded = true).width(width)

@Composable
private fun ClipTile(
    clip: Clip,
    selected: Boolean,
    tag: String,
    width: Dp,
    modifier: Modifier,
    onDrag: (Long, Long) -> Unit,
    onMove: (Int) -> Unit,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    // A few frames along the clip, repeated to fill it.
    val frames by produceState(emptyList<ImageBitmap>(), clip.uri, clip.startMs, clip.endMs) {
        value = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, Uri.parse(clip.uri))
                (0 until 6).mapNotNull {
                    r.getFrameAtTime((clip.startMs + 100 + (clip.endMs - clip.startMs - 100) * it / 6) * 1000)?.asImageBitmap()
                }
            } catch (e: RuntimeException) {
                emptyList()
            } finally {
                r.release()
            }
        }
    }
    val widthPx = with(LocalDensity.current) { width.toPx() }
    val drag by rememberUpdatedState(onDrag)
    val move by rememberUpdatedState(onMove)
    var lifted by remember { mutableStateOf(0f) }
    Box(
        modifier
            .wrapContentWidth(Alignment.Start, unbounded = true)
            .offset { IntOffset(lifted.roundToInt(), 0) }
            // Hold a clip, then slide it to a new place.
            .pointerInput(widthPx) {
                detectDragGesturesAfterLongPress(
                    onDragEnd = { val by = (lifted / widthPx).roundToInt(); lifted = 0f; if (by != 0) move(by) },
                    onDragCancel = { lifted = 0f },
                ) { change, amount -> change.consume(); lifted += amount.x }
            }
            .width(width)
            .height(MAIN)
            .clip(RoundedCornerShape(6.dp))
            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color(0xFF333333), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
    ) {
        if (frames.isNotEmpty()) {
            val count = (width / MAIN).toInt().coerceIn(1, 40) + 1
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true)) {
                repeat(count) {
                    Image(frames[it * frames.size / count], null, Modifier.size(MAIN), contentScale = ContentScale.Crop)
                }
            }
        }
        if (selected) listOf(true, false).forEach { left ->
            // Pull an edge to trim, or to bring back what was trimmed.
            var pulled by remember { mutableStateOf(0f) }
            val perPx by rememberUpdatedState((clip.endMs - clip.startMs) / widthPx)
            Box(
                Modifier
                    .align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                    .width(16.dp).fillMaxHeight()
                    .background(Color.White.copy(alpha = 0.9f))
                    .testTag(if (left) "handleLeft" else "handleRight")
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { pulled = 0f },
                            onDragEnd = {
                                val by = (pulled * perPx).toLong()
                                if (left) drag(by, 0) else drag(0, by)
                            },
                        ) { change, amount -> change.consume(); pulled += amount }
                    },
                contentAlignment = Alignment.Center,
            ) { Text(if (left) "\u2039" else "\u203A", color = Color.Black) }
        }
        if (!clip.muted) Waveform(
            clip.uri, clip.startMs, clip.endMs,
            Modifier.align(Alignment.BottomStart).fillMaxWidth().height(10.dp), Color(0x88FFFFFF),
        )
        if (width >= 48.dp) Text(
            "${"%.2f".format(clip.durationMs / 1000f)}s" +
                if (clip.curve.isNotEmpty() || clip.curvePoints.isNotEmpty()) " curve" else if (clip.speed != 1f) " ${clip.speed}x" else "",
            Modifier.align(Alignment.BottomStart).padding(start = if (selected) 18.dp else 4.dp, bottom = 3.dp)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            fontSize = 10.sp,
        )
    }
}
