package dev.glasscut.app

import androidx.compose.ui.text.font.FontFamily
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The same colour changes the export makes, as one matrix for the screen. */
fun colourOf(clip: Clip): ColorMatrix {
    val total = ColorMatrix()
    fun then(vararg m: Float) = total.postConcat(ColorMatrix(m))
    fun scale(r: Float, g: Float, b: Float, shift: Float) =
        then(r, 0f, 0f, 0f, shift, 0f, g, 0f, 0f, shift, 0f, 0f, b, 0f, shift, 0f, 0f, 0f, 1f, 0f)
    when (clip.filter) {
        "mono" -> total.postConcat(ColorMatrix().apply { setSaturation(0f) })
        "invert" -> scale(-1f, -1f, -1f, 255f)
        "warm" -> scale(1.2f, 1f, 0.8f, 0f)
        "cool" -> scale(0.8f, 1f, 1.2f, 0f)
    }
    if (clip.brightness != 0f) scale(1f, 1f, 1f, clip.brightness * 255f)
    if (clip.contrast != 0f) {
        val k = (1f + clip.contrast) / (1.0001f - clip.contrast)
        scale(k, k, k, 127.5f * (1f - k))
    }
    if (clip.saturation != 0f) total.postConcat(ColorMatrix().apply { setSaturation(1f + clip.saturation) })
    return total
}

/** The same transition pictures the export draws, over the player. */
@Composable
private fun TransitionPreview(timeline: Timeline, playheadMs: Long, width: Dp, height: Dp) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val (w, h) = with(density) {
        val scale = minOf(1f, 640f / maxOf(width.toPx(), height.toPx(), 1f))
        (width.toPx() * scale).toInt().coerceAtLeast(2) to (height.toPx() * scale).toInt().coerceAtLeast(2)
    }
    val transition = timeline.transitionAt(playheadMs)
    // The last frame before every cut that has a transition, ready before it is needed.
    val wanted = timeline.clips.indices.filter { i ->
        timeline.clips[i].transition != "none" || timeline.clips.getOrNull(i + 1)?.transition != null &&
            timeline.clips[i + 1].transition != "none"
    }.map { timeline.clips[it] }
    val stills by produceState(emptyMap<Long, Bitmap>(), wanted, w, h, timeline.background) {
        value = withContext(Dispatchers.IO) { wanted.associate { it.id to lastFrame(context, it, w, h, timeline.background) } }
    }
    val old = transition?.let { stills[timeline.clips[it.from].id] } ?: return
    Image(
        transitionPicture(transition, old).asImageBitmap(), null,
        Modifier.fillMaxSize().alpha(transition.opacity).testTag("transition"),
        contentScale = ContentScale.FillBounds,
    )
}

/** Largest box of the given shape that fits. */
private fun fit(aspect: Float, width: Dp, height: Dp): Pair<Dp, Dp> {
    val w = min(width, height * aspect)
    return w to w / aspect
}

/** Shows the clip under the playhead on the chosen canvas, as it will export. */
@Composable
fun Preview(player: ExoPlayer, timeline: Timeline, playheadMs: Long, modifier: Modifier) {
    val context = LocalContext.current
    val clip = timeline.clips.getOrNull(timeline.indexAt(playheadMs))
    val first = timeline.clips.firstOrNull()
    val sizes by produceState(emptyMap<String, Pair<Int, Int>>(), timeline.clips.map { it.uri }) {
        value = withContext(Dispatchers.IO) {
            timeline.clips.map { it.uri }.distinct().associateWith { displaySize(context, it) }
        }
    }
    fun aspect(c: Clip?): Float {
        val (w, h) = sizes[c?.uri] ?: (16 to 9)
        val whole = if ((c?.rotation ?: 0) % 180 != 0) h.toFloat() / w else w.toFloat() / h
        if (c == null) return whole
        return whole * (1f - c.cropLeft - c.cropRight) / (1f - c.cropTop - c.cropBottom)
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val canvas = fit(aspectOf(timeline.ratio) ?: aspect(first), maxWidth, maxHeight)
        val picture = fit(aspect(clip), canvas.first, canvas.second)
        val turned = (clip?.rotation ?: 0) % 180 != 0
        val density = LocalDensity.current
        Box(
            Modifier.size(canvas.first, canvas.second).clipToBounds()
                .background(Color(backgroundColour(timeline.background))).testTag("preview"),
            contentAlignment = Alignment.Center,
        ) {
            // The picture under the playhead, for the parts the player cannot draw itself.
            val moment = clip?.sourceAt(playheadMs - timeline.startOf(timeline.indexAt(playheadMs)))?.let { it / 200 * 200 }
            // Looks, masks and adjustment layers are drawn by the export's own shader on a still.
            val shades = if (clip == null) emptyList() else buildList {
                val local = (playheadMs - timeline.startOf(timeline.indexAt(playheadMs))) / 200 * 200
                add(clip.shadeAt(local))
                timeline.adjustments.filter { it.visibleAt(playheadMs) }.sortedBy { it.track }.forEach {
                    add(Shade(it.look, it.mask, playheadMs - it.startMs, seed = 0.5f))
                }
            }.filterNot { it.isPlain }
            val needed = clip != null && (clip.area != "none" || clip.lut.isNotEmpty() || timeline.background == "blur" || shades.isNotEmpty())
            val still by produceState<Bitmap?>(null, clip, moment, needed, shades) {
                value = if (!needed) null else withContext(Dispatchers.IO) {
                    val (w, h) = sizes[clip!!.uri] ?: (16 to 9)
                    val wide = 360
                    val tall = (wide / aspect(clip)).toInt().coerceAtLeast(2)
                    shadePicture(frameAt(context, clip, moment!!, wide, tall), shades)
                }
            }
            val shown = still
            val wallpaper = backgroundUri(timeline.background)
            if (wallpaper != null) {
                val behind by produceState<Bitmap?>(null, wallpaper) {
                    value = withContext(Dispatchers.IO) { coverPicture(context, wallpaper, 720, 720) }
                }
                behind?.let {
                    Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            if (timeline.background == "blur" && shown != null) {
                Image(
                    softened(shown).asImageBitmap(), null, Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            val cutLeft = clip?.cropLeft ?: 0f
            val cutTop = clip?.cropTop ?: 0f
            val cutRight = clip?.cropRight ?: 0f
            val cutBottom = clip?.cropBottom ?: 0f
            val wholeW = picture.first / (1f - cutLeft - cutRight)
            val wholeH = picture.second / (1f - cutTop - cutBottom)
            val index = timeline.indexAt(playheadMs)
            val motion = if (clip == null) Motion() else {
                val local = playheadMs - timeline.startOf(index)
                val own = motionAt(clip.effect, local)
                val set = clip.movedAt(local)
                Motion(
                    own.dx + set.dx, own.dy + set.dy, own.scale * set.scale, own.turn + set.turn,
                    maxOf(own.white, set.white),
                )
            }
            val zoom = if (clip?.zoom == true) zoomAt(playheadMs - timeline.startOf(index), clip.durationMs) else 1f
            Box(Modifier.requiredSize(picture.first, picture.second).clipToBounds(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom * motion.scale
                        scaleY = zoom * motion.scale
                        translationX = motion.dx * size.width
                        translationY = motion.dy * size.height
                        rotationZ = motion.turn
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(
                        factory = { TextureView(it).also(player::setVideoTextureView) },
                        modifier = Modifier
                            .offset(wholeW * ((cutRight - cutLeft) / 2f), wholeH * ((cutBottom - cutTop) / 2f))
                            .requiredSize(if (turned) wholeH else wholeW, if (turned) wholeW else wholeH),
                        update = { view ->
                            // Export turns anticlockwise for positive degrees; views turn clockwise.
                            view.rotation = -(clip?.rotation ?: 0).toFloat()
                            view.scaleX = if (clip?.flipped == true) -1f else 1f
                            val paint = Paint().apply {
                                if (clip != null) colorFilter = ColorMatrixColorFilter(colourOf(clip))
                            }
                            view.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
                            view.setLayerPaint(paint)
                        },
                    )
                    // The player cannot grade with a colour table, so a graded still covers it.
                    if (clip != null && (clip.lut.isNotEmpty() || shades.isNotEmpty()) && shown != null) {
                        Image(
                            shown.asImageBitmap(), null, Modifier.fillMaxSize().testTag("graded"),
                            contentScale = ContentScale.FillBounds,
                        )
                    }
                }
            }
            if (clip != null && clip.area != "none" && shown != null) {
                val patch = remember(shown, clip) { areaPatch(shown, clip) }
                Image(
                    patch.asImageBitmap(), null,
                    Modifier.requiredSize(picture.first, picture.second).testTag("areaPatch"),
                    contentScale = ContentScale.FillBounds,
                )
            }
            if (motion.white > 0f) {
                Box(Modifier.requiredSize(picture.first, picture.second).background(Color.White.copy(alpha = motion.white)))
            }
            TransitionPreview(timeline, playheadMs, canvas.first, canvas.second)
            LayerPreview(timeline, playheadMs, canvas.first, canvas.second)
            TitlePreview(timeline, playheadMs, canvas.first, canvas.second)
            val dark = timeline.fadeAt(playheadMs)
            if (dark > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dark)))
            if (clip != null && clip.text.isNotBlank()) {
                val local = playheadMs - timeline.startOf(index)
                Text(
                    clip.text,
                    Modifier.testTag("caption")
                        .offset(y = canvas.second * (-textHeight(clip.textPlace) / 2f))
                        .alpha(if (clip.textFadeIn) (local / (2f * FADE_MS)).coerceIn(0f, 1f) else 1f),
                    color = Color(textColour(clip.textColor)),
                    fontFamily = remember(clip.font) { readFont(clip.font)?.let { FontFamily(it) } },
                    fontSize = with(density) { (canvas.second * textScale(clip.textSize)).toSp() },
                )
            }
        }
    }
}

/** The same text pictures the export draws, placed the same way. */
@Composable
private fun TitlePreview(timeline: Timeline, playheadMs: Long, width: Dp, height: Dp) {
    val density = LocalDensity.current
    val tall = with(density) { height.toPx() }.toInt().coerceAtLeast(2)
    val wide = with(density) { width.toPx() }.toInt().coerceAtLeast(2)
    timeline.titles.forEachIndexed { i, title ->
        if (!title.visibleAt(playheadMs)) return@forEachIndexed
        val picture = remember(title, tall, wide) { titleBitmap(title, tall, wide) }
        val (alpha, scale, rise) = title.lookAt(playheadMs)
        val (w, h) = with(density) { picture.width.toDp() to picture.height.toDp() }
        Image(
            picture.asImageBitmap(), null,
            Modifier.offset(x = width * (title.x / 2f), y = height * (-(title.y + rise) / 2f))
                .requiredSize(w, h)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .alpha(alpha).testTag("shownTitle$i"),
        )
    }
}
