@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings

/** The last picture of a clip as it appears on a [width] by [height] canvas, edits included. */
fun lastFrame(context: Context, clip: Clip, width: Int, height: Int, background: String = "black"): Bitmap =
    frameAt(context, clip, clip.endMs - 40, width, height, background, if (clip.zoom) ZOOM_TO else 1f)

/** A very soft copy: shrunk small and stretched again when drawn. */
fun softened(picture: Bitmap): Bitmap =
    Bitmap.createScaledBitmap(picture, 24, (24 * picture.height / picture.width).coerceAtLeast(1), true)

/** One picture of a clip at [sourceMs] of its video, on a [width] by [height] canvas. */
fun frameAt(
    context: Context,
    clip: Clip,
    sourceMs: Long,
    width: Int,
    height: Int,
    background: String = "black",
    zoom: Float = 1f,
): Bitmap {
    val canvasBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(canvasBitmap)
    canvas.drawColor(backgroundColour(background))
    val r = MediaMetadataRetriever()
    val raw = try {
        r.setDataSource(context, Uri.parse(clip.uri))
        r.getFrameAtTime(sourceMs.coerceAtLeast(clip.startMs) * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
    } catch (e: RuntimeException) {
        null
    } finally {
        r.release()
    } ?: return canvasBitmap
    // Turn and mirror, then crop: the same order as the clip's own effects.
    val turn = Matrix().apply {
        postScale(if (clip.flipped) -1f else 1f, 1f)
        postRotate(-clip.rotation.toFloat())
    }
    val turned = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, turn, true)
    val x = (turned.width * clip.cropLeft).toInt()
    val y = (turned.height * clip.cropTop).toInt()
    val w = (turned.width * (1f - clip.cropLeft - clip.cropRight)).toInt().coerceAtLeast(1)
    val h = (turned.height * (1f - clip.cropTop - clip.cropBottom)).toInt().coerceAtLeast(1)
    var cut = Bitmap.createBitmap(turned, x, y, w, h)
    val lut = if (clip.lut.isEmpty()) null else readLut(clip.lut)
    if (lut != null) {
        val small = Bitmap.createScaledBitmap(cut, minOf(w, width), (minOf(w, width) * h / w).coerceAtLeast(1), true)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        lut.apply(pixels)
        cut = Bitmap.createBitmap(pixels, small.width, small.height, Bitmap.Config.ARGB_8888)
    }
    val scale = minOf(width.toFloat() / cut.width, height.toFloat() / cut.height)
    val fitW = cut.width * scale
    val fitH = cut.height * scale
    val box = RectF((width - fitW) / 2, (height - fitH) / 2, (width + fitW) / 2, (height + fitH) / 2)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(colourOf(clip)) }
    if (background == "blur") {
        val cover = maxOf(width.toFloat() / cut.width, height.toFloat() / cut.height)
        val cw = cut.width * cover
        val ch = cut.height * cover
        val all = RectF((width - cw) / 2, (height - ch) / 2, (width + cw) / 2, (height + ch) / 2)
        canvas.drawBitmap(softened(cut), null, all, paint)
    }
    backgroundUri(background)?.let { canvas.drawBitmap(coverPicture(context, it, width, height), 0f, 0f, null) }
    canvas.save()
    canvas.clipRect(box)
    canvas.scale(zoom, zoom, width / 2f, height / 2f)
    canvas.drawBitmap(cut, null, box, paint)
    canvas.restore()
    return canvasBitmap
}

/** Only the marked part of [picture], treated as export treats it; the rest is see-through. */
fun areaPatch(picture: Bitmap, clip: Clip): Bitmap {
    val w = picture.width
    val h = picture.height
    val all = IntArray(w * h).also { picture.getPixels(it, 0, w, 0, 0, w, h) }
    val out = IntArray(w * h)
    val cx = clip.areaX * w
    val cy = clip.areaY * h
    val half = clip.areaSize * h / 2f
    fun at(x: Float, y: Float) = all[y.toInt().coerceIn(0, h - 1) * w + x.toInt().coerceIn(0, w - 1)]
    val soft = if (clip.area == "blur") Bitmap.createScaledBitmap(softened(picture), w, h, true) else null
    val step = (half / 2f).coerceAtLeast(1f)
    for (y in 0 until h) for (x in 0 until w) {
        val dx = x + 0.5f - cx
        val dy = y + 0.5f - cy
        val square = kotlin.math.abs(dx) < half && kotlin.math.abs(dy) < half
        out[y * w + x] = when (clip.area) {
            "mosaic" -> if (!square) 0 else
                at(cx + Math.round(dx / step) * step, cy + Math.round(dy / step) * step)
            "blur" -> if (!square) 0 else soft!!.getPixel(x, y)
            else -> if (dx * dx + dy * dy >= half * half) 0 else at(cx + dx / 2f, cy + dy / 2f)
        }
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

/** What lies over the clip at one moment of a transition. Preview and export both draw this. */
fun transitionPicture(transition: Transition, old: Bitmap): Bitmap {
    val p = transition.progress
    val w = old.width
    val h = old.height
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    when (transition.kind) {
        "black" -> canvas.drawColor(Color.BLACK)
        "white" -> canvas.drawColor(Color.WHITE)
        "slide" -> canvas.drawBitmap(old, -w * p, 0f, paint)
        "wipe" -> {
            canvas.clipRect(w * p, 0f, w.toFloat(), h.toFloat())
            canvas.drawBitmap(old, 0f, 0f, paint)
        }
        "zoom" -> {
            canvas.scale(1f + p, 1f + p, w / 2f, h / 2f)
            canvas.drawBitmap(old, 0f, 0f, paint)
        }
        "slideright" -> canvas.drawBitmap(old, w * p, 0f, paint)
        "slideup" -> canvas.drawBitmap(old, 0f, -h * p, paint)
        "slidedown" -> canvas.drawBitmap(old, 0f, h * p, paint)
        "wiperight", "wipeup", "wipedown" -> {
            when (transition.kind) {
                "wiperight" -> canvas.clipRect(0f, 0f, w * (1f - p), h.toFloat())
                "wipeup" -> canvas.clipRect(0f, 0f, w.toFloat(), h * (1f - p))
                else -> canvas.clipRect(0f, h * p, w.toFloat(), h.toFloat())
            }
            canvas.drawBitmap(old, 0f, 0f, paint)
        }
        "circle" -> {
            val hole = Path().apply { addCircle(w / 2f, h / 2f, p * kotlin.math.hypot(w / 2f, h / 2f), Path.Direction.CW) }
            canvas.clipOutPath(hole)
            canvas.drawBitmap(old, 0f, 0f, paint)
        }
        "blinds", "checker", "clock" -> {
            val keep = Path()
            if (transition.kind == "blinds") for (i in 0 until 8) {
                keep.addRect(0f, h * (i + p) / 8f, w.toFloat(), h * (i + 1) / 8f, Path.Direction.CW)
            } else if (transition.kind == "checker") {
                // Every other square goes in the first half, the rest in the second.
                for (x in 0 until 8) for (y in 0 until 8) {
                    val q = (p * 2 - (x + y) % 2).coerceIn(0f, 1f)
                    keep.addRect(w * (x + q) / 8f, h * y / 8f, w * (x + 1) / 8f, h * (y + 1) / 8f, Path.Direction.CW)
                }
            } else {
                val r = kotlin.math.hypot(w.toFloat(), h.toFloat())
                keep.moveTo(w / 2f, h / 2f)
                keep.arcTo(RectF(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r), -90f + 360f * p, (360f * (1f - p)).coerceAtMost(359.9f))
                keep.close()
            }
            canvas.clipPath(keep)
            canvas.drawBitmap(old, 0f, 0f, paint)
        }
        "spin" -> {
            canvas.rotate(180f * p, w / 2f, h / 2f)
            canvas.scale(1f - p, 1f - p, w / 2f, h / 2f)
            canvas.drawBitmap(old, 0f, 0f, paint)
        }
        "shrink" -> {
            canvas.scale(1f - p, 1f - p, w / 2f, h / 2f)
            canvas.drawBitmap(old, 0f, 0f, paint)
        }
        "squeeze" -> {
            canvas.scale(1f - p, 1f, w / 2f, h / 2f)
            canvas.drawBitmap(old, 0f, 0f, paint)
        }
        "split" -> {
            val half = w / 2
            canvas.drawBitmap(old, Rect(0, 0, half, h), RectF(-half * p, 0f, half - half * p, h.toFloat()), paint)
            canvas.drawBitmap(old, Rect(half, 0, w, h), RectF(half + half * p, 0f, w + half * p, h.toFloat()), paint)
        }
        else -> canvas.drawBitmap(old, 0f, 0f, paint)
    }
    return out
}

/** Draws the transitions of one exported item, which begins [offsetMs] into the clip at [index]. */
class TransitionOverlay(
    private val context: Context,
    private val timeline: Timeline,
    private val index: Int,
    private val offsetMs: Long,
    private val width: Int,
    private val height: Int,
) : BitmapOverlay() {
    private var firstUs = Long.MAX_VALUE
    private val stills = HashMap<Int, Bitmap>()
    private val nothing by lazy { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }

    private fun now(us: Long): Transition? {
        firstUs = minOf(firstUs, us)
        return timeline.transitionIn(index, offsetMs + (us - firstUs) / 1000)
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val transition = now(presentationTimeUs) ?: return nothing
        val old = stills.getOrPut(transition.from) {
            lastFrame(context, timeline.clips[transition.from], width, height)
        }
        return transitionPicture(transition, old)
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
        OverlaySettings.Builder().setAlphaScale(now(presentationTimeUs)?.opacity ?: 0f).build()
}
