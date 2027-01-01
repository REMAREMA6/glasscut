@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings

/** The last picture of a clip as it appears on a [width] by [height] canvas, edits included. */
fun lastFrame(context: Context, clip: Clip, width: Int, height: Int): Bitmap {
    val canvasBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(canvasBitmap)
    canvas.drawColor(Color.BLACK)
    val r = MediaMetadataRetriever()
    val raw = try {
        r.setDataSource(context, Uri.parse(clip.uri))
        r.getFrameAtTime((clip.endMs - 40).coerceAtLeast(clip.startMs) * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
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
    val cut = Bitmap.createBitmap(turned, x, y, w, h)
    val zoom = if (clip.zoom) ZOOM_TO else 1f
    val scale = minOf(width.toFloat() / w, height.toFloat() / h)
    val fitW = w * scale
    val fitH = h * scale
    val box = RectF((width - fitW) / 2, (height - fitH) / 2, (width + fitW) / 2, (height + fitH) / 2)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(colourOf(clip)) }
    canvas.save()
    canvas.clipRect(box)
    canvas.scale(zoom, zoom, width / 2f, height / 2f)
    canvas.drawBitmap(cut, null, box, paint)
    canvas.restore()
    return canvasBitmap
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
