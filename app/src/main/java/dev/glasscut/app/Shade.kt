@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

private const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

/** One pass of a fragment shader over each frame, into a frame of [size] (the input's if not given). */
private class Pass(
    useHdr: Boolean,
    fragment: String,
    private val size: ((Int, Int) -> Size)?,
    private val uniforms: (Int, Int) -> Map<String, FloatArray>,
) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(VERTEX, fragment)
    private var values = emptyMap<String, FloatArray>()

    init {
        program.setBufferAttribute(
            "aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        values = uniforms(inputWidth, inputHeight)
        return size?.invoke(inputWidth, inputHeight) ?: Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("uTex", inputTexId, 0)
            values.forEach { (name, value) -> program.setFloatsUniform(name, value) }
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        program.delete()
    }
}

private const val SOFT = """
vec3 soft(vec2 at) {
  vec3 sum = vec3(0.0);
  for (int i = -5; i <= 5; i++) {
    for (int j = -5; j <= 5; j++) {
      sum += texture2D(uTex, clamp(at + vec2(float(i), float(j)) * 0.008, 0.0, 1.0)).rgb;
    }
  }
  return sum / 121.0;
}
"""

private const val HEAD = """
precision highp float;
uniform sampler2D uTex;
varying vec2 vUv;
"""

private const val MOSAIC = HEAD + """
uniform vec2 uCentre;
uniform vec2 uHalf;
void main() {
  vec2 d = vUv - uCentre;
  vec2 at = vUv;
  if (abs(d.x) < uHalf.x && abs(d.y) < uHalf.y) {
    vec2 cell = uHalf * 0.5;
    at = uCentre + floor(d / cell + 0.5) * cell;
  }
  gl_FragColor = texture2D(uTex, clamp(at, 0.0, 1.0));
}
"""

private const val BLUR = HEAD + SOFT + """
uniform vec2 uCentre;
uniform vec2 uHalf;
void main() {
  vec2 d = abs(vUv - uCentre);
  gl_FragColor = d.x < uHalf.x && d.y < uHalf.y ? vec4(soft(vUv), 1.0) : texture2D(uTex, vUv);
}
"""

private const val MAGNIFY = HEAD + """
uniform vec2 uCentre;
uniform vec2 uHalf;
void main() {
  vec2 d = vUv - uCentre;
  vec2 at = length(d / uHalf) < 1.0 ? uCentre + d * 0.5 : vUv;
  gl_FragColor = texture2D(uTex, at);
}
"""

private const val PLACE = HEAD + """
uniform vec2 uPart;
"""

private const val ON_COLOUR = PLACE + """
uniform vec3 uColour;
void main() {
  vec2 p = (vUv - 0.5) / uPart + 0.5;
  bool inside = p.x >= 0.0 && p.x <= 1.0 && p.y >= 0.0 && p.y <= 1.0;
  gl_FragColor = inside ? texture2D(uTex, p) : vec4(uColour, 1.0);
}
"""

private const val ON_BLUR = PLACE + SOFT + """
void main() {
  vec2 p = (vUv - 0.5) / uPart + 0.5;
  bool inside = p.x >= 0.0 && p.x <= 1.0 && p.y >= 0.0 && p.y <= 1.0;
  vec2 cover = uPart / min(uPart.x, uPart.y);
  gl_FragColor = inside ? texture2D(uTex, p) : vec4(soft((vUv - 0.5) / cover + 0.5), 1.0);
}
"""

/** Mosaic, blur or magnifier over the part of the picture the clip marks. */
class Area(private val clip: Clip) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val fragment = when (clip.area) { "mosaic" -> MOSAIC; "blur" -> BLUR; else -> MAGNIFY }
        return Pass(useHdr, fragment, null) { w, h ->
            val half = clip.areaSize / 2f
            mapOf(
                // Textures run from the bottom up.
                "uCentre" to floatArrayOf(clip.areaX, 1f - clip.areaY),
                "uHalf" to floatArrayOf(half * h / w, half),
            )
        }
    }
}

/** Fits the picture onto a canvas of [width] by [height] over a colour or a blurred copy of itself. */
class Backdrop(private val width: Int, private val height: Int, private val background: String) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val blur = background == "blur"
        return Pass(useHdr, if (blur) ON_BLUR else ON_COLOUR, { _, _ -> Size(width, height) }) { w, h ->
            val scale = minOf(width.toFloat() / w, height.toFloat() / h)
            val part = floatArrayOf(w * scale / width, h * scale / height)
            if (blur) mapOf("uPart" to part) else {
                val c = backgroundColour(background)
                mapOf(
                    "uPart" to part,
                    "uColour" to floatArrayOf((c shr 16 and 0xFF) / 255f, (c shr 8 and 0xFF) / 255f, (c and 0xFF) / 255f),
                )
            }
        }
    }
}
