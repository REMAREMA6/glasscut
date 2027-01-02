@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings

private const val LONG_SIDE = 640

private fun shrink(source: Bitmap): Bitmap {
    val factor = minOf(1f, LONG_SIDE.toFloat() / maxOf(source.width, source.height))
    return Bitmap.createScaledBitmap(
        source,
        (source.width * factor).toInt().coerceAtLeast(1),
        (source.height * factor).toInt().coerceAtLeast(1),
        true,
    )
}

/** The picture of one layer at any moment, masked and keyed. Preview and export both use it. */
class LayerPictures(private val context: Context, private val layer: Layer) {
    private val video by lazy { MediaMetadataRetriever().apply { setDataSource(context, Uri.parse(layer.uri)) } }
    private var lastStep = -1L
    private var last: Bitmap? = null

    @Synchronized
    fun at(localMs: Long): Bitmap {
        val step = if (layer.isVideo) (layer.fromMs + localMs.coerceIn(0, layer.durationMs)) / 33 else 0L
        last?.let { if (step == lastStep) return it }
        val raw = when {
            layer.uri.startsWith("sticker:") -> sticker(layer.uri.removePrefix("sticker:"))
            layer.isVideo -> video.getFrameAtTime(step * 33_000, MediaMetadataRetriever.OPTION_CLOSEST)
            else -> context.contentResolver.openInputStream(Uri.parse(layer.uri)).use {
                BitmapFactory.decodeStream(it)
            }
        }
        val picture = raw?.let { finish(shrink(it)) } ?: last ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        lastStep = step
        last = picture
        return picture
    }

    private fun finish(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        removeColour(pixels, layer.chroma)
        applyMask(pixels, w, h, layer.mask)
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun sticker(emoji: String): Bitmap {
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 200f; textAlign = Paint.Align.CENTER }
        Canvas(bitmap).drawText(emoji, 128f, 128f - (paint.ascent() + paint.descent()) / 2, paint)
        return bitmap
    }
}

/** Draws a layer into one exported item which begins at [offsetMs] on the timeline. */
class LayerOverlay(
    private val layer: Layer,
    private val pictures: LayerPictures,
    private val offsetMs: Long,
    private val frameWidth: Int,
) : BitmapOverlay() {
    private var firstUs = Long.MAX_VALUE

    private fun timeline(us: Long): Long {
        firstUs = minOf(firstUs, us)
        return offsetMs + (us - firstUs) / 1000
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap =
        pictures.at(timeline(presentationTimeUs) - layer.startMs)

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        val ms = timeline(presentationTimeUs)
        val pose = layer.poseAt(ms)
        val size = pose.scale * frameWidth / pictures.at(ms - layer.startMs).width
        return OverlaySettings.Builder()
            .setBackgroundFrameAnchor(pose.x, pose.y)
            .setScale(size, size)
            .setRotationDegrees(-pose.turn)
            .setAlphaScale(if (layer.visibleAt(ms)) pose.opacity else 0f)
            .build()
    }
}
