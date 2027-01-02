@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/** Draws the layer as it stands at [ms] on the timeline onto an empty canvas the size of [into]. */
fun drawLayer(into: Bitmap, layer: Layer, pictures: LayerPictures, ms: Long) {
    val canvas = Canvas(into)
    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    if (!layer.visibleAt(ms)) return
    val picture = pictures.at(ms - layer.startMs)
    val pose = layer.poseAt(ms)
    val w = pose.scale * into.width
    val h = w * picture.height / picture.width
    val x = (pose.x + 1f) / 2f * into.width
    val y = (1f - pose.y) / 2f * into.height
    canvas.rotate(pose.turn, x, y)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (pose.opacity * 255).toInt() }
    canvas.drawBitmap(picture, null, RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2), paint)
}

private const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private fun fragment(mode: String): String {
    val sum = when (mode) {
        "multiply" -> "b * t"
        "screen" -> "1.0 - (1.0 - b) * (1.0 - t)"
        "overlay" -> "mix(2.0 * b * t, 1.0 - 2.0 * (1.0 - b) * (1.0 - t), step(0.5, b))"
        "add" -> "min(b + t, 1.0)"
        "darken" -> "min(b, t)"
        "lighten" -> "max(b, t)"
        "difference" -> "abs(b - t)"
        else -> "t"
    }
    return """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uLayer;
varying vec2 vUv;
void main() {
  vec3 b = texture2D(uTex, vUv).rgb;
  vec4 top = texture2D(uLayer, vec2(vUv.x, 1.0 - vUv.y));
  vec3 t = top.a > 0.0 ? top.rgb / top.a : vec3(0.0);
  gl_FragColor = vec4(mix(b, $sum, top.a), 1.0);
}
"""
}

/** Mixes one layer into an exported item which begins at [offsetMs] on the timeline. */
class Blend(private val layer: Layer, private val pictures: LayerPictures, private val offsetMs: Long) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        object : BaseGlShaderProgram(useHdr, 1) {
            private val program = GlProgram(VERTEX, fragment(layer.blend))
            private var canvas: Bitmap? = null
            private var texture = 0
            private var firstUs = Long.MAX_VALUE

            init {
                program.setBufferAttribute(
                    "aFramePosition", GlUtil.getNormalizedCoordinateBounds(),
                    GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
                )
            }

            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                canvas = Bitmap.createBitmap(inputWidth, inputHeight, Bitmap.Config.ARGB_8888)
                return Size(inputWidth, inputHeight)
            }

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                try {
                    firstUs = minOf(firstUs, presentationTimeUs)
                    val bitmap = canvas!!
                    drawLayer(bitmap, layer, pictures, offsetMs + (presentationTimeUs - firstUs) / 1000)
                    program.use()
                    if (texture == 0) {
                        val made = IntArray(1)
                        GLES20.glGenTextures(1, made, 0)
                        texture = made[0]
                    }
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                    for (name in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, GLES20.GL_LINEAR)
                    }
                    for (name in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, GLES20.GL_CLAMP_TO_EDGE)
                    }
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
                    program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                    program.setSamplerTexIdUniform("uLayer", texture, 1)
                    program.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    GlUtil.checkGlError()
                } catch (e: GlUtil.GlException) {
                    throw VideoFrameProcessingException(e, presentationTimeUs)
                }
            }

            override fun release() {
                super.release()
                if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
                program.delete()
            }
        }
}
