@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings

/** A piece of text on its own timing, anywhere on the canvas. */
data class Title(
    val id: Long,
    val text: String,
    val startMs: Long,
    val durationMs: Long,
    /** Centre, from -1 (left, bottom) to 1 (right, top). */
    val x: Float = 0f,
    val y: Float = 0f,
    /** Letter height as a share of the canvas height. */
    val size: Float = 0.08f,
    /** "#RRGGBB"; words can differ, in order, separated by commas. */
    val color: String = "#FFFFFF",
    /** Outline width and glow radius as shares of the letter height; shadow on or off. */
    val outline: Float = 0f,
    val glow: Float = 0f,
    val shadow: Boolean = false,
    /** Extra space between letters, in letter heights. */
    val spacing: Float = 0f,
    /** "none", "fade", "pop" or "rise". */
    val anim: String = "none",
    val font: String = "",
    val track: Int = 0,
) {
    fun visibleAt(ms: Long) = ms >= startMs && ms < startMs + durationMs

    /** Opacity, size and upward shift at [ms]. */
    fun lookAt(ms: Long): Triple<Float, Float, Float> {
        if (!visibleAt(ms)) return Triple(0f, 1f, 0f)
        val t = ((ms - startMs) / 250f).coerceIn(0f, 1f)
        val out = 1f - (1f - t) * (1f - t)
        return when (anim) {
            "fade" -> Triple(minOf(t, ((startMs + durationMs - ms) / 250f).coerceIn(0f, 1f)), 1f, 0f)
            "pop" -> Triple(1f, 0.4f + 0.6f * out + 0.15f * kotlin.math.sin(t * Math.PI.toFloat()), 0f)
            "rise" -> Triple(t, 1f, -0.12f * (1f - out))
            else -> Triple(1f, 1f, 0f)
        }
    }
}

val TITLE_ANIMS = listOf("none" to "No animation", "fade" to "Fade", "pop" to "Pop", "rise" to "Rise")

private fun colourOr(text: String) = runCatching { Color.parseColor(text.trim()) }.getOrDefault(Color.WHITE)

/** Breaks [text] into lines no wider than [max], at spaces where it can, inside a word where it must. */
fun wrapText(text: String, max: Float, measure: (String) -> Float): List<String> = text.split("\n").flatMap { line ->
    val out = mutableListOf<String>()
    var current: String? = null
    line.split(" ").forEach { word ->
        val joined = current?.let { "$it $word" } ?: word
        if (measure(joined) <= max) {
            current = joined
        } else {
            current?.let { out += it }
            var rest = word
            while (rest.length > 1 && measure(rest) > max) {
                var n = rest.length - 1
                while (n > 1 && measure(rest.take(n)) > max) n--
                out += rest.take(n)
                rest = rest.drop(n)
            }
            current = rest
        }
    }
    out + (current ?: "")
}

/** The title as a picture for a canvas of this size. Preview and export both use it. */
fun titleBitmap(title: Title, canvasHeight: Int, canvasWidth: Int): Bitmap {
    val height = (title.size * canvasHeight).coerceAtLeast(8f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = height
        letterSpacing = title.spacing
        readFont(title.font)?.let { typeface = it }
    }
    val colours = title.color.split(",").map(::colourOr)
    val room = height * (0.3f + title.outline + title.glow)
    val lines = wrapText(title.text, canvasWidth * 0.94f - 2 * room) { paint.measureText(it) }
    val wide = lines.maxOf { paint.measureText(it) }
    val bitmap = Bitmap.createBitmap(
        (wide + 2 * room).toInt().coerceAtLeast(1),
        (lines.size * height * 1.25f + 2 * room).toInt(), Bitmap.Config.ARGB_8888,
    )
    val canvas = Canvas(bitmap)
    var word = 0
    lines.forEachIndexed { n, line ->
        var x = (bitmap.width - paint.measureText(line)) / 2
        val y = room + height * (1.25f * n + 1f)
        line.split(" ").forEach { part ->
            val colour = colours[word++ % colours.size]
            paint.style = Paint.Style.FILL
            if (title.glow > 0f) {
                paint.color = colour
                paint.setShadowLayer(height * title.glow, 0f, 0f, colour)
                canvas.drawText(part, x, y, paint)
            }
            if (title.shadow) paint.setShadowLayer(height * 0.08f, height * 0.06f, height * 0.06f, Color.BLACK)
            if (title.outline > 0f) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = height * title.outline * 2
                paint.color = Color.BLACK
                canvas.drawText(part, x, y, paint)
                paint.style = Paint.Style.FILL
                paint.clearShadowLayer()
            }
            paint.color = colour
            canvas.drawText(part, x, y, paint)
            paint.clearShadowLayer()
            x += paint.measureText("$part ")
        }
    }
    return bitmap
}

/** Draws a title into one exported item which begins at [offsetMs] on the timeline. */
class TitleOverlay(private val title: Title, private val offsetMs: Long, canvasHeight: Int, canvasWidth: Int) : BitmapOverlay() {
    private val picture = titleBitmap(title, canvasHeight, canvasWidth)
    private var firstUs = Long.MAX_VALUE

    private fun timeline(us: Long): Long {
        firstUs = minOf(firstUs, us)
        return offsetMs + (us - firstUs) / 1000
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        timeline(presentationTimeUs)
        return picture
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        val (alpha, scale, rise) = title.lookAt(timeline(presentationTimeUs))
        return OverlaySettings.Builder()
            .setBackgroundFrameAnchor(title.x, title.y + rise)
            .setScale(scale, scale)
            .setAlphaScale(alpha)
            .build()
    }
}
