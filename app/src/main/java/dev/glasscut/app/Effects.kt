@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.text.style.MetricAffectingSpan
import android.text.TextPaint
import android.graphics.Typeface
import java.io.File
import androidx.media3.effect.SingleColorLut
import android.net.Uri
import android.graphics.Color
import android.graphics.Matrix
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.effect.Crop
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer

/** Picture changes that preview and export share. */
fun Clip.lookEffects(): List<Effect> = buildList {
    if (rotation != 0 || flipped) {
        add(
            ScaleAndRotateTransformation.Builder()
                .setRotationDegrees(rotation.toFloat())
                .setScale(if (flipped) -1f else 1f, 1f)
                .build()
        )
    }
    if (cropLeft + cropTop + cropRight + cropBottom > 0f) {
        add(Crop(-1f + 2f * cropLeft, 1f - 2f * cropRight, -1f + 2f * cropBottom, 1f - 2f * cropTop))
    }
    if (lut.isNotEmpty()) readLut(lut)?.let { add(SingleColorLut.createFromCube(it.cube())) }
    when (filter) {
        "mono" -> add(RgbFilter.createGrayscaleFilter())
        "invert" -> add(RgbFilter.createInvertedFilter())
        "warm" -> add(RgbAdjustment.Builder().setRedScale(1.2f).setBlueScale(0.8f).build())
        "cool" -> add(RgbAdjustment.Builder().setRedScale(0.8f).setBlueScale(1.2f).build())
    }
    if (brightness != 0f) add(Brightness(brightness))
    if (contrast != 0f) add(Contrast(contrast))
    if (saturation != 0f) add(HslAdjustment.Builder().adjustSaturation(saturation * 100f).build())
}

fun readLut(uri: String): Lut? =
    runCatching { parseCube(File(requireNotNull(Uri.parse(uri).path)).readText()) }.getOrNull()

/** Fades from and to black. Use a new instance for every clip. */
class Fade(private val durationMs: Long, private val offsetMs: Long = 0) : RgbMatrix {
    private var firstUs = Long.MAX_VALUE

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        firstUs = minOf(firstUs, presentationTimeUs)
        val light = 1f - fadeDarkness(offsetMs + (presentationTimeUs - firstUs) / 1000, durationMs)
        return floatArrayOf(light, 0f, 0f, 0f, 0f, light, 0f, 0f, 0f, 0f, light, 0f, 0f, 0f, 0f, 1f)
    }
}

/** Slow zoom in over the whole clip. Use a new instance for every clip. */
class Zoom(private val durationMs: Long, private val offsetMs: Long = 0) : MatrixTransformation {
    private var firstUs = Long.MAX_VALUE

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        firstUs = minOf(firstUs, presentationTimeUs)
        val scale = zoomAt(offsetMs + (presentationTimeUs - firstUs) / 1000, durationMs)
        return Matrix().apply { setScale(scale, scale) }
    }
}

/** The moving effects. [aspect] is width over height, so turning does not squash the picture. */
class Move(private val effect: String, private val aspect: Float, private val offsetMs: Long = 0) : MatrixTransformation {
    private var firstUs = Long.MAX_VALUE

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        firstUs = minOf(firstUs, presentationTimeUs)
        val m = motionAt(effect, offsetMs + (presentationTimeUs - firstUs) / 1000)
        return Matrix().apply {
            setScale(m.scale * aspect, m.scale)
            postRotate(-m.turn)
            postScale(1f / aspect, 1f)
            postTranslate(2f * m.dx, -2f * m.dy)
        }
    }
}

/** The light effects: washes the picture towards white. */
class Flash(private val effect: String, private val offsetMs: Long = 0) : RgbMatrix {
    private var firstUs = Long.MAX_VALUE

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        firstUs = minOf(firstUs, presentationTimeUs)
        val white = motionAt(effect, offsetMs + (presentationTimeUs - firstUs) / 1000).white
        val keep = 1f - white
        return floatArrayOf(keep, 0f, 0f, 0f, 0f, keep, 0f, 0f, 0f, 0f, keep, 0f, white, white, white, 1f)
    }
}

/** Fades the sound of one clip in and out. Use a new instance for every clip. */
class SoundFade(private val durationMs: Long, private val offsetMs: Long = 0) : BaseAudioProcessor() {
    private var frames = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining())
        while (inputBuffer.hasRemaining()) {
            val ms = offsetMs + frames * 1000 / inputAudioFormat.sampleRate
            val gain = 1f - fadeDarkness(ms, durationMs)
            repeat(inputAudioFormat.channelCount) {
                out.putShort((inputBuffer.short * gain).toInt().toShort())
            }
            frames++
        }
        out.flip()
    }

    override fun onFlush() { frames = 0 }
}

/** Follows the clip's volume points. Use a new instance for every clip. */
class VolumePoints(private val points: List<Pair<Long, Float>>, private val offsetMs: Long = 0) : BaseAudioProcessor() {
    private var frames = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining())
        while (inputBuffer.hasRemaining()) {
            val level = pointLevel(points, offsetMs + frames * 1000 / inputAudioFormat.sampleRate)
            repeat(inputAudioFormat.channelCount) {
                out.putShort((inputBuffer.short * level).toInt().coerceIn(-32768, 32767).toShort())
            }
            frames++
        }
        out.flip()
    }

    override fun onFlush() { frames = 0 }
}

fun textColour(name: String): Int = when (name) {
    "black" -> Color.BLACK
    "yellow" -> Color.YELLOW
    "red" -> Color.RED
    else -> Color.WHITE
}

/** Text height as a fraction of the picture height. */
fun textScale(size: Int): Float = when (size) { 0 -> 1f / 14; 2 -> 1f / 5; else -> 1f / 8 }

fun textHeight(place: String): Float = when (place) { "top" -> 0.65f; "bottom" -> -0.65f; else -> 0f }

/** The clip's caption, sized to the output height. Use a new instance for every segment. */
fun readFont(uri: String): Typeface? = if (uri.isEmpty()) null else
    runCatching { Typeface.createFromFile(requireNotNull(Uri.parse(uri).path)) }.getOrNull()

private class FontSpan(private val face: Typeface) : MetricAffectingSpan() {
    override fun updateDrawState(paint: TextPaint) { paint.typeface = face }
    override fun updateMeasureState(paint: TextPaint) { paint.typeface = face }
}

fun textEffect(clip: Clip, outputHeight: Int, outputWidth: Int, offsetMs: Long): Effect {
    val paint = TextPaint().apply {
        textSize = (outputHeight * textScale(clip.textSize)).toInt().toFloat()
        readFont(clip.font)?.let { typeface = it }
    }
    val text = wrapText(clip.text, outputWidth * 0.92f) { paint.measureText(it) }.joinToString("\n")
    val styled = SpannableString(text)
    val flags = Spanned.SPAN_INCLUSIVE_EXCLUSIVE
    styled.setSpan(ForegroundColorSpan(textColour(clip.textColor)), 0, text.length, flags)
    readFont(clip.font)?.let { styled.setSpan(FontSpan(it), 0, text.length, flags) }
    styled.setSpan(AbsoluteSizeSpan((outputHeight * textScale(clip.textSize)).toInt()), 0, text.length, flags)
    val overlay: TextureOverlay = object : TextOverlay() {
        private var firstUs = Long.MAX_VALUE
        override fun getText(presentationTimeUs: Long) = styled
        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
            firstUs = minOf(firstUs, presentationTimeUs)
            val local = offsetMs + (presentationTimeUs - firstUs) / 1000
            val alpha = if (clip.textFadeIn) (local.toFloat() / (2 * FADE_MS)).coerceIn(0f, 1f) else 1f
            return OverlaySettings.Builder()
                .setBackgroundFrameAnchor(0f, textHeight(clip.textPlace))
                .setAlphaScale(alpha)
                .build()
        }
    }
    return OverlayEffect(ImmutableList.of(overlay))
}

/** Keyframes and timed effects of a clip. Use a new instance for every segment. */
class ClipMove(private val clip: Clip, private val aspect: Float, private val offsetMs: Long = 0) : MatrixTransformation {
    private var firstUs = Long.MAX_VALUE

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        firstUs = minOf(firstUs, presentationTimeUs)
        val m = clip.movedAt(offsetMs + (presentationTimeUs - firstUs) / 1000)
        return Matrix().apply {
            setScale(m.scale * aspect, m.scale)
            postRotate(-m.turn)
            postScale(1f / aspect, 1f)
            postTranslate(2f * m.dx, -2f * m.dy)
        }
    }
}

class HitFlash(private val clip: Clip, private val offsetMs: Long = 0) : RgbMatrix {
    private var firstUs = Long.MAX_VALUE

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        firstUs = minOf(firstUs, presentationTimeUs)
        val white = clip.movedAt(offsetMs + (presentationTimeUs - firstUs) / 1000).white
        val keep = 1f - white
        return floatArrayOf(keep, 0f, 0f, 0f, 0f, keep, 0f, 0f, 0f, 0f, keep, 0f, white, white, white, 1f)
    }
}
