package dev.glasscut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.net.Uri

/** The file of a picture background, or null for a colour or blur. */
fun backgroundUri(background: String): String? =
    if (background.startsWith("picture:")) background.removePrefix("picture:") else null

/** The picture cut to fill a canvas of [width] by [height]. */
fun coverPicture(context: Context, uri: String, width: Int, height: Int): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val picture = runCatching { loadPhoto(context, Uri.parse(uri), maxOf(width, height)) }.getOrNull()
        ?: return out.apply { eraseColor(Color.BLACK) }
    val scale = maxOf(width.toFloat() / picture.width, height.toFloat() / picture.height)
    val w = picture.width * scale
    val h = picture.height * scale
    Canvas(out).drawBitmap(
        picture, null, RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2),
        Paint(Paint.FILTER_BITMAP_FLAG),
    )
    return out
}

/** The picture background with a hole where video of the shape [aspect] shows. */
fun surround(context: Context, uri: String, width: Int, height: Int, aspect: Float): Bitmap {
    val out = coverPicture(context, uri, width, height)
    val w = minOf(width.toFloat(), height * aspect)
    val h = w / aspect
    val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    Canvas(out).drawRect((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2, clear)
    return out
}
