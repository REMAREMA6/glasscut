package dev.glasscut.app

/** Where a layer is at one moment: centre in -1..1 (y upwards) and width as a share of the canvas. */
data class Pose(val x: Float, val y: Float, val scale: Float)

data class Key(val atMs: Long, val x: Float, val y: Float, val scale: Float)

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
) {
    fun visibleAt(ms: Long) = ms >= startMs && ms < startMs + durationMs

    fun poseAt(ms: Long): Pose {
        if (keys.isEmpty()) return Pose(x, y, scale)
        val local = ms - startMs
        val next = keys.indexOfFirst { it.atMs > local }
        if (next == 0) return keys.first().pose()
        if (next < 0) return keys.last().pose()
        val a = keys[next - 1]
        val b = keys[next]
        val t = (local - a.atMs).toFloat() / (b.atMs - a.atMs)
        fun mix(from: Float, to: Float) = from + (to - from) * t
        return Pose(mix(a.x, b.x), mix(a.y, b.y), mix(a.scale, b.scale))
    }

    /** Records the current position as a keyframe at [ms], or removes the one already there. */
    fun toggleKey(ms: Long): Layer {
        val local = (ms - startMs).coerceIn(0, durationMs)
        val near = keys.filter { kotlin.math.abs(it.atMs - local) < 100 }
        return if (near.isNotEmpty()) copy(keys = keys - near.toSet())
        else copy(keys = (keys + Key(local, x, y, scale)).sortedBy { it.atMs })
    }

    /** Moves or resizes; with keyframes this edits the one at [ms], adding it if needed. */
    fun place(ms: Long, change: (Pose) -> Pose): Layer {
        val pose = change(poseAt(ms))
        val moved = copy(x = pose.x, y = pose.y, scale = pose.scale)
        if (keys.isEmpty()) return moved
        val local = (ms - startMs).coerceIn(0, durationMs)
        val others = keys.filter { kotlin.math.abs(it.atMs - local) >= 100 }
        return moved.copy(keys = (others + Key(local, pose.x, pose.y, pose.scale)).sortedBy { it.atMs })
    }

    private fun Key.pose() = Pose(x, y, scale)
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
