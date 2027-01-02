package dev.glasscut.app

/** Where a layer is at one moment: centre in -1..1 (y upwards) and width as a share of the canvas. */
data class Pose(
    val x: Float,
    val y: Float,
    val scale: Float,
    /** Degrees clockwise. */
    val turn: Float = 0f,
    val opacity: Float = 1f,
)

data class Key(
    val atMs: Long,
    val x: Float,
    val y: Float,
    val scale: Float,
    val turn: Float = 0f,
    val opacity: Float = 1f,
)

val BLENDS = listOf(
    "normal" to "Normal", "multiply" to "Multiply", "screen" to "Screen", "overlay" to "Overlay",
    "add" to "Add", "darken" to "Darken", "lighten" to "Lighten", "difference" to "Difference",
)

/** One channel, 0 to 1, of [top] mixed onto [base]. The export shader does the same sums. */
fun mixChannel(mode: String, base: Float, top: Float): Float = when (mode) {
    "multiply" -> base * top
    "screen" -> 1f - (1f - base) * (1f - top)
    "overlay" -> if (base < 0.5f) 2f * base * top else 1f - 2f * (1f - base) * (1f - top)
    "add" -> minOf(1f, base + top)
    "darken" -> minOf(base, top)
    "lighten" -> maxOf(base, top)
    "difference" -> kotlin.math.abs(base - top)
    else -> top
}

/** Mixes [top] onto [base] where [top] has anything; the rest of the result is see-through. */
fun blendPixels(mode: String, base: IntArray, top: IntArray): IntArray = IntArray(base.size) { i ->
    val t = top[i]
    val alpha = (t ushr 24) / 255f
    if (alpha == 0f) 0 else {
        var out = 0xFF shl 24
        for (shift in intArrayOf(16, 8, 0)) {
            val b = (base[i] shr shift and 0xFF) / 255f
            val mixed = mixChannel(mode, b, (t shr shift and 0xFF) / 255f)
            out = out or (((b + (mixed - b) * alpha) * 255f + 0.5f).toInt() shl shift)
        }
        out
    }
}

const val LINEAR = "0:0:1:1"

/** Speed curves between keyframes, as the two handles of a Bezier curve "x1:y1:x2:y2". */
val CURVES = listOf(LINEAR to "Linear", "0.42:0:1:1" to "Ease in", "0:0:0.58:1" to "Ease out", "0.42:0:0.58:1" to "Ease both")

fun curveHandles(curve: String): List<Float> =
    curve.split(":").mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 4 } ?: listOf(0f, 0f, 1f, 1f)

/** How far along the change is when the time between two keyframes is [t] of the way through. */
fun ease(curve: String, t: Float): Float {
    val (x1, y1, x2, y2) = curveHandles(curve)
    fun bezier(a: Float, b: Float, s: Float) = 3 * (1 - s) * (1 - s) * s * a + 3 * (1 - s) * s * s * b + s * s * s
    var low = 0f
    var high = 1f
    repeat(24) {
        val mid = (low + high) / 2
        if (bezier(x1.coerceIn(0f, 1f), x2.coerceIn(0f, 1f), mid) < t) low = mid else high = mid
    }
    return bezier(y1, y2, (low + high) / 2)
}

/** A picture, video or sticker drawn on top of the main track. Times are on the timeline. */
data class Layer(
    val id: Long,
    /** A file uri, or "sticker:" followed by the emoji. */
    val uri: String,
    val isVideo: Boolean,
    val startMs: Long,
    val durationMs: Long,
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 0.4f,
    val opacity: Float = 1f,
    val mask: String = "none",
    val chroma: String = "none",
    /** Positions over time, counted from [startMs]; empty means it stays put. */
    val keys: List<Key> = emptyList(),
    val turn: Float = 0f,
    val curve: String = LINEAR,
    /** How it mixes with what is under it; see [BLENDS]. */
    val blend: String = "normal",
    /** Timeline row, from 1; higher rows are drawn over lower ones. 0 takes the first free one. */
    val track: Int = 0,
    /** Where in a video it starts playing. */
    val fromMs: Long = 0,
) {
    fun visibleAt(ms: Long) = ms >= startMs && ms < startMs + durationMs

    fun poseAt(ms: Long): Pose {
        if (keys.isEmpty()) return Pose(x, y, scale, turn, opacity)
        val local = ms - startMs
        val next = keys.indexOfFirst { it.atMs > local }
        if (next == 0) return keys.first().pose()
        if (next < 0) return keys.last().pose()
        val a = keys[next - 1]
        val b = keys[next]
        val t = ease(curve, (local - a.atMs).toFloat() / (b.atMs - a.atMs))
        fun mix(from: Float, to: Float) = from + (to - from) * t
        return Pose(
            mix(a.x, b.x), mix(a.y, b.y), mix(a.scale, b.scale), mix(a.turn, b.turn),
            mix(a.opacity, b.opacity).coerceIn(0f, 1f),
        )
    }

    /** Records the current position as a keyframe at [ms], or removes the one already there. */
    fun toggleKey(ms: Long): Layer {
        val local = (ms - startMs).coerceIn(0, durationMs)
        val near = keys.filter { kotlin.math.abs(it.atMs - local) < 100 }
        return if (near.isNotEmpty()) copy(keys = keys - near.toSet())
        else poseAt(ms).let { p ->
            copy(keys = (keys + Key(local, p.x, p.y, p.scale, p.turn, p.opacity)).sortedBy { it.atMs })
        }
    }

    /** Moves or resizes; with keyframes this edits the one at [ms], adding it if needed. */
    fun place(ms: Long, change: (Pose) -> Pose): Layer {
        val pose = change(poseAt(ms))
        val moved = copy(x = pose.x, y = pose.y, scale = pose.scale, turn = pose.turn, opacity = pose.opacity)
        if (keys.isEmpty()) return moved
        val local = (ms - startMs).coerceIn(0, durationMs)
        val others = keys.filter { kotlin.math.abs(it.atMs - local) >= 100 }
        val key = Key(local, pose.x, pose.y, pose.scale, pose.turn, pose.opacity)
        return moved.copy(keys = (others + key).sortedBy { it.atMs })
    }

    private fun Key.pose() = Pose(x, y, scale, turn, opacity)
}

/**
 * Makes pixels of the key colour see-through. [key] is "green", "blue", or "hue:H:T" for any colour:
 * H in degrees around the colour wheel, T how far either side of it still counts.
 */
fun removeColour(pixels: IntArray, key: String) {
    if (key == "none") return
    val any = if (key.startsWith("hue:")) key.split(":").drop(1).map { it.toFloat() } else null
    for (i in pixels.indices) {
        val p = pixels[i]
        val r = p shr 16 and 0xFF
        val g = p shr 8 and 0xFF
        val b = p and 0xFF
        val hit = when {
            any != null -> {
                val most = maxOf(r, g, b)
                val spread = most - minOf(r, g, b)
                // Greys, near-greys and near-black have no colour to speak of.
                if (most < 50 || spread * 10 < most * 3) false else {
                    val hue = hueOf(r, g, b)
                    val apart = kotlin.math.abs(hue - any[0]) % 360f
                    minOf(apart, 360f - apart) <= any[1]
                }
            }
            key == "green" -> g > 90 && g > r * 13 / 10 && g > b * 13 / 10
            else -> b > 90 && b > r * 13 / 10 && b > g * 13 / 10
        }
        if (hit) pixels[i] = 0
    }
}

fun hueOf(r: Int, g: Int, b: Int): Float {
    val most = maxOf(r, g, b)
    val spread = (most - minOf(r, g, b)).toFloat()
    if (spread == 0f) return 0f
    val sixth = when (most) {
        r -> ((g - b) / spread + 6f) % 6f
        g -> (b - r) / spread + 2f
        else -> (r - g) / spread + 4f
    }
    return sixth * 60f
}

/** Cuts a picture to a circle (ellipse) or to rounded corners. */
fun applyMask(pixels: IntArray, width: Int, height: Int, mask: String) {
    if (mask == "none") return
    val corner = minOf(width, height) * 0.2f
    for (y in 0 until height) for (x in 0 until width) {
        val inside = if (mask == "circle") {
            val dx = (x + 0.5f) / width * 2 - 1
            val dy = (y + 0.5f) / height * 2 - 1
            dx * dx + dy * dy <= 1f
        } else {
            val dx = maxOf(corner - (x + 0.5f), (x + 0.5f) - (width - corner), 0f)
            val dy = maxOf(corner - (y + 0.5f), (y + 0.5f) - (height - corner), 0f)
            dx * dx + dy * dy <= corner * corner
        }
        if (!inside) pixels[y * width + x] = 0
    }
}
