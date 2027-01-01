@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.Effect
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import com.google.common.collect.ImmutableList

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

/** Fades from and to black. Use a new instance for every clip. */
class Fade(private val durationMs: Long) : RgbMatrix {
    private var firstUs = Long.MAX_VALUE

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        firstUs = minOf(firstUs, presentationTimeUs)
        val light = 1f - fadeDarkness((presentationTimeUs - firstUs) / 1000, durationMs)
        return floatArrayOf(light, 0f, 0f, 0f, 0f, light, 0f, 0f, 0f, 0f, light, 0f, 0f, 0f, 0f, 1f)
    }
}

/** White text in the middle of the frame, sized to the output height. */
fun textEffect(text: String, outputHeight: Int): Effect {
    val styled = SpannableString(text)
    val flags = Spanned.SPAN_INCLUSIVE_EXCLUSIVE
    styled.setSpan(ForegroundColorSpan(Color.WHITE), 0, text.length, flags)
    styled.setSpan(AbsoluteSizeSpan(outputHeight / 8), 0, text.length, flags)
    val overlay: TextureOverlay = TextOverlay.createStaticTextOverlay(styled)
    return OverlayEffect(ImmutableList.of(overlay))
}
