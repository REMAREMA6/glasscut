@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.BlurMaskFilter
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The input and output levels of the master curve at 0, 1/4, 1/2, 3/4 and 1. */
val STRAIGHT = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
const val NEUTRAL = "#808080"

/** Everything done to the picture's colour and texture. All zero (and neutral) changes nothing. */
data class Look(
    val exposure: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val curve: List<Float> = STRAIGHT,
    /** Colour wheels: the colour pushed into the dark, middle and bright parts; grey is none. */
    val shadowColor: String = NEUTRAL,
    val midColor: String = NEUTRAL,
    val highColor: String = NEUTRAL,
    val grain: Float = 0f,
    val glow: Float = 0f,
    val vignette: Float = 0f,
    val sharpen: Float = 0f,
    val zoomBlur: Float = 0f,
    val motionBlur: Float = 0f,
    val blurAngle: Float = 0f,
    val rgbSplit: Float = 0f,
    val glitch: Float = 0f,
) {
    val isPlain get() = this == Look(blurAngle = blurAngle)

    /** The named sliders, in the order the editor offers them: name, value and lowest value. */
    fun sliders(): List<Triple<String, Float, Float>> = listOf(
        Triple("exposure", exposure, -1f), Triple("temperature", temperature, -1f), Triple("tint", tint, -1f),
        Triple("highlights", highlights, -1f), Triple("shadows", shadows, -1f), Triple("grain", grain, 0f),
        Triple("glow", glow, 0f), Triple("vignette", vignette, 0f), Triple("sharpen", sharpen, 0f),
        Triple("zoomBlur", zoomBlur, 0f), Triple("motionBlur", motionBlur, 0f), Triple("rgbSplit", rgbSplit, 0f),
        Triple("glitch", glitch, 0f),
    )

    fun with(name: String, value: Float): Look = when (name) {
        "exposure" -> copy(exposure = value)
        "temperature" -> copy(temperature = value)
        "tint" -> copy(tint = value)
        "highlights" -> copy(highlights = value)
        "shadows" -> copy(shadows = value)
        "grain" -> copy(grain = value)
        "glow" -> copy(glow = value)
        "vignette" -> copy(vignette = value)
        "sharpen" -> copy(sharpen = value)
        "zoomBlur" -> copy(zoomBlur = value)
        "motionBlur" -> copy(motionBlur = value)
        "blurAngle" -> copy(blurAngle = value)
        "rgbSplit" -> copy(rgbSplit = value)
        "glitch" -> copy(glitch = value)
        else -> this
    }
}

/** Where a mask sits [atMs] into its clip or adjustment: shifted and sized from where it was drawn. */
data class MaskKey(val atMs: Long, val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f)

/** A shape drawn by hand, as shares of the picture from its top left. */
data class Mask(
    val points: List<Pair<Float, Float>> = emptyList(),
    val feather: Float = 0.02f,
    val invert: Boolean = false,
    val keys: List<MaskKey> = emptyList(),
) {
    fun keyAt(ms: Long): MaskKey {
        if (keys.isEmpty()) return MaskKey(ms)
        val next = keys.indexOfFirst { it.atMs > ms }
        if (next == 0) return keys.first()
        if (next < 0) return keys.last()
        val a = keys[next - 1]
        val b = keys[next]
        val t = (ms - a.atMs).toFloat() / (b.atMs - a.atMs)
        fun mix(from: Float, to: Float) = from + (to - from) * t
        return MaskKey(ms, mix(a.dx, b.dx), mix(a.dy, b.dy), mix(a.scale, b.scale))
    }

    /** The shape as it stands [ms] in, following the tracking points. */
    fun pointsAt(ms: Long): List<Pair<Float, Float>> {
        if (points.isEmpty()) return points
        val key = keyAt(ms)
        val cx = points.map { it.first }.average().toFloat()
        val cy = points.map { it.second }.average().toFloat()
        return points.map { (x, y) -> (cx + (x - cx) * key.scale + key.dx) to (cy + (y - cy) * key.scale + key.dy) }
    }

    /** Records a tracking point at [ms], replacing one within 100 ms. */
    fun track(ms: Long, dx: Float, dy: Float, scale: Float = keyAt(ms).scale): Mask =
        copy(keys = (keys.filter { kotlin.math.abs(it.atMs - ms) >= 100 } + MaskKey(ms, dx, dy, scale)).sortedBy { it.atMs })
}

/** A look laid over every clip for a while. */
data class Adjustment(
    val id: Long,
    val startMs: Long,
    val durationMs: Long,
    val look: Look = Look(),
    val mask: Mask? = null,
    val track: Int = 0,
) {
    fun visibleAt(ms: Long) = ms >= startMs && ms < startMs + durationMs
}

/** The part of the picture left showing at one moment, as shares cut from each side. */
data class Cut(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    val isNone get() = left + top + right + bottom == 0f
}

/** One look as it applies to one frame. */
data class Shade(val look: Look, val mask: Mask? = null, val maskMs: Long = 0, val cut: Cut = Cut(), val seed: Float = 0f) {
    val isPlain get() = look.isPlain && cut.isNone
}

/** A clip's own look [localMs] into it, with the blur and glitch of its timed effects added. */
fun Clip.shadeAt(localMs: Long): Shade {
    var now = look
    hits.forEach { hit ->
        val into = localMs - hit.atMs
        if (into < 0 || into >= hit.lengthMs) return@forEach
        val left = 1f - into.toFloat() / hit.lengthMs
        val power = (hit.strength * left * left).coerceIn(0f, 1f)
        when (hit.kind) {
            "zoomblur" -> now = now.copy(zoomBlur = maxOf(now.zoomBlur, power))
            "motionblur" -> now = now.copy(motionBlur = maxOf(now.motionBlur, power))
            "whip" -> now = now.copy(motionBlur = maxOf(now.motionBlur, power), blurAngle = 0f)
            "glitch" -> now = now.copy(glitch = maxOf(now.glitch, power), rgbSplit = maxOf(now.rgbSplit, power))
        }
    }
    val key = keyAt(localMs)
    return Shade(
        now, mask, localMs, Cut(key.cropLeft, key.cropTop, key.cropRight, key.cropBottom),
        seed = (localMs / 33 % 97) / 97f + 0.013f,
    )
}

/** Whether a clip ever needs the look pass. */
val Clip.isShaded get() = !look.isPlain || keys.any { it.cropLeft + it.cropTop + it.cropRight + it.cropBottom > 0f } ||
    hits.any { it.kind in listOf("zoomblur", "motionblur", "whip", "glitch") }

/** The mask as a grey picture: red is how much of the look applies. */
fun maskBitmap(mask: Mask, ms: Long, width: Int, height: Int): Bitmap {
    val w = width.coerceIn(2, 480)
    val h = (w * height / width.coerceAtLeast(1)).coerceAtLeast(2)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(if (mask.invert) Color.WHITE else Color.BLACK)
    val points = mask.pointsAt(ms)
    if (points.size < 3) return out
    val path = Path()
    points.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * w, y * h) else path.lineTo(x * w, y * h) }
    path.close()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (mask.invert) Color.BLACK else Color.WHITE
        if (mask.feather > 0f) maskFilter = BlurMaskFilter(mask.feather * w, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawPath(path, paint)
    return out
}

private const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

private const val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uMask;
varying vec2 vUv;
uniform float uExposure, uTemperature, uTint, uHighlights, uShadows, uGrain, uGlow, uVignette, uSharpen;
uniform float uZoom, uMotion, uAngle, uSplit, uGlitch, uSeed, uMasked;
uniform vec3 uShadowTint, uMidTint, uHighTint;
uniform vec4 uCurve;
uniform float uCurveTop;
uniform vec4 uCut;
uniform vec2 uPixel;

float noise(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }

vec3 take(vec2 p) {
  float s = uSplit * 0.03;
  return vec3(texture2D(uTex, p + vec2(s, 0.0)).r, texture2D(uTex, p).g, texture2D(uTex, p - vec2(s, 0.0)).b);
}

float bend(float v) {
  float x = clamp(v, 0.0, 1.0) * 4.0;
  if (x < 1.0) return mix(uCurve.x, uCurve.y, x);
  if (x < 2.0) return mix(uCurve.y, uCurve.z, x - 1.0);
  if (x < 3.0) return mix(uCurve.z, uCurve.w, x - 2.0);
  return mix(uCurve.w, uCurveTop, x - 3.0);
}

void main() {
  vec3 plain = texture2D(uTex, vUv).rgb;
  vec2 uv = vUv;
  if (uGlitch > 0.0) {
    float band = floor(uv.y * 14.0);
    float r = noise(vec2(band, uSeed * 31.0));
    if (r > 0.5) uv.x += (r - 0.75) * 0.3 * uGlitch;
  }
  vec3 c;
  if (uZoom > 0.0 || uMotion > 0.0) {
    vec2 way = vec2(cos(uAngle), sin(uAngle)) * uMotion * 0.12;
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 16; i++) {
      float t = float(i) / 15.0;
      sum += take(0.5 + (uv - 0.5) * (1.0 - uZoom * 0.3 * t) + way * (t - 0.5));
    }
    c = sum / 16.0;
  } else {
    c = take(uv);
  }
  if (uSharpen > 0.0) {
    vec3 around = (take(uv + vec2(uPixel.x, 0.0)) + take(uv - vec2(uPixel.x, 0.0))
      + take(uv + vec2(0.0, uPixel.y)) + take(uv - vec2(0.0, uPixel.y))) * 0.25;
    c += (c - around) * uSharpen * 3.0;
  }
  if (uGlow > 0.0) {
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 16; i++) {
      float a = float(i) * 0.3926991;
      float d = (mod(float(i), 2.0) < 0.5) ? 0.02 : 0.045;
      sum += max(texture2D(uTex, uv + vec2(cos(a), sin(a)) * d).rgb - 0.4, 0.0);
    }
    c += sum / 16.0 * uGlow * 2.5;
  }
  c *= pow(2.0, uExposure * 1.5);
  c *= vec3(1.0 + 0.3 * uTemperature, 1.0 - 0.25 * uTint, 1.0 - 0.3 * uTemperature);
  float l = dot(clamp(c, 0.0, 1.0), vec3(0.299, 0.587, 0.114));
  c += uShadows * 0.35 * (1.0 - smoothstep(0.0, 0.6, l));
  c += uHighlights * 0.35 * smoothstep(0.4, 1.0, l);
  c += (uShadowTint - 0.502) * (1.0 - smoothstep(0.0, 0.5, l));
  c += (uMidTint - 0.502) * (1.0 - abs(l - 0.5) * 2.0);
  c += (uHighTint - 0.502) * smoothstep(0.5, 1.0, l);
  c = vec3(bend(c.r), bend(c.g), bend(c.b));
  if (uVignette > 0.0) c *= 1.0 - uVignette * smoothstep(0.25, 0.7, distance(vUv, vec2(0.5)));
  if (uGrain > 0.0) c += (noise(floor(vUv / (uPixel * 2.0)) * 0.013 + uSeed) - 0.5) * uGrain * 0.5;
  c = clamp(c, 0.0, 1.0);
  if (uMasked > 0.5) c = mix(plain, c, texture2D(uMask, vec2(vUv.x, 1.0 - vUv.y)).r);
  if (vUv.x < uCut.x || vUv.x > 1.0 - uCut.z || 1.0 - vUv.y < uCut.y || 1.0 - vUv.y > 1.0 - uCut.w) c = vec3(0.0);
  gl_FragColor = vec4(c, 1.0);
}
"""

/** The one shader behind looks, masks and adjustment layers, for export and preview alike. */
private class LookShader {
    private val program = GlProgram(VERTEX, FRAGMENT)
    private var maskTexture = 0

    init {
        program.setBufferAttribute(
            "aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
        )
    }

    private fun upload(unit: Int, texture: Int, bitmap: Bitmap) {
        GLES20.glActiveTexture(unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        for (name in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, GLES20.GL_LINEAR)
        }
        for (name in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, GLES20.GL_CLAMP_TO_EDGE)
        }
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
    }

    fun draw(inputTexId: Int, width: Int, height: Int, shade: Shade) {
        if (maskTexture == 0) maskTexture = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
        program.use()
        val mask = shade.mask?.takeIf { it.points.size >= 3 }
        upload(
            GLES20.GL_TEXTURE1, maskTexture,
            if (mask != null) maskBitmap(mask, shade.maskMs, width, height)
            else Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888),
        )
        program.setSamplerTexIdUniform("uTex", inputTexId, 0)
        program.setSamplerTexIdUniform("uMask", maskTexture, 1)
        val look = shade.look
        fun one(name: String, value: Float) = program.setFloatUniform(name, value)
        one("uExposure", look.exposure); one("uTemperature", look.temperature); one("uTint", look.tint)
        one("uHighlights", look.highlights); one("uShadows", look.shadows); one("uGrain", look.grain)
        one("uGlow", look.glow); one("uVignette", look.vignette); one("uSharpen", look.sharpen)
        one("uZoom", look.zoomBlur); one("uMotion", look.motionBlur)
        one("uAngle", Math.toRadians(look.blurAngle.toDouble()).toFloat())
        one("uSplit", look.rgbSplit); one("uGlitch", look.glitch); one("uSeed", shade.seed)
        one("uMasked", if (mask != null) 1f else 0f)
        fun wheel(name: String, colour: String) {
            val c = runCatching { Color.parseColor(colour) }.getOrDefault(Color.GRAY)
            program.setFloatsUniform(name, floatArrayOf(Color.red(c) / 255f, Color.green(c) / 255f, Color.blue(c) / 255f))
        }
        wheel("uShadowTint", look.shadowColor); wheel("uMidTint", look.midColor); wheel("uHighTint", look.highColor)
        val curve = if (look.curve.size == 5) look.curve else STRAIGHT
        program.setFloatsUniform("uCurve", floatArrayOf(curve[0], curve[1], curve[2], curve[3]))
        one("uCurveTop", curve[4])
        program.setFloatsUniform("uCut", floatArrayOf(shade.cut.left, shade.cut.top, shade.cut.right, shade.cut.bottom))
        program.setFloatsUniform("uPixel", floatArrayOf(1f / width, 1f / height))
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    fun release() {
        if (maskTexture != 0) GLES20.glDeleteTextures(1, intArrayOf(maskTexture), 0)
        program.delete()
    }
}

/** A look whose settings depend on the time since the item's first frame, for export. */
class LookEffect(private val offsetMs: Long, private val at: (Long) -> Shade) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        object : BaseGlShaderProgram(useHdr, 1) {
            private val shader = LookShader()
            private var width = 2
            private var height = 2
            private var firstUs = Long.MAX_VALUE

            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                width = inputWidth
                height = inputHeight
                return Size(inputWidth, inputHeight)
            }

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                try {
                    firstUs = minOf(firstUs, presentationTimeUs)
                    shader.draw(inputTexId, width, height, at(offsetMs + (presentationTimeUs - firstUs) / 1000))
                } catch (e: GlUtil.GlException) {
                    throw VideoFrameProcessingException(e, presentationTimeUs)
                }
            }

            override fun release() {
                super.release()
                shader.release()
            }
        }
}

/** The same shader run on one picture, for the preview. Call off the main thread. */
fun shadePicture(picture: Bitmap, shades: List<Shade>): Bitmap {
    val wanted = shades.filterNot { it.isPlain }
    if (wanted.isEmpty()) return picture
    val w = picture.width
    val h = picture.height
    synchronized(Offscreen) {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(display, version, 0, version, 1)
        val configs = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(
            display,
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE,
            ), 0, configs, 0, 1, IntArray(1), 0,
        )
        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0,
        )
        try {
            EGL14.eglMakeCurrent(display, surface, surface, context)
            GLES20.glViewport(0, 0, w, h)
            val shader = LookShader()
            val input = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
            val upside = android.graphics.Matrix().apply { postScale(1f, -1f) }
            var now = picture
            wanted.forEach { shade ->
                // Video frames reach the shader bottom row first, so the picture is handed over the same way.
                val flipped = Bitmap.createBitmap(now, 0, 0, w, h, upside, false)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, input)
                for (name in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, GLES20.GL_LINEAR)
                }
                for (name in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, GLES20.GL_CLAMP_TO_EDGE)
                }
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, flipped, 0)
                shader.draw(input, w, h, shade)
                val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
                val read = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                read.copyPixelsFromBuffer(pixels)
                now = Bitmap.createBitmap(read, 0, 0, w, h, upside, false)
            }
            shader.release()
            GLES20.glDeleteTextures(1, intArrayOf(input), 0)
            return now
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
    }
}

private object Offscreen
