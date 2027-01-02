package dev.glasscut.app

/** Where a main clip sits at a moment [atMs] into it: size, shift (shares of the canvas, right and up), turn. */
data class ClipKey(
    val atMs: Long, val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f, val turn: Float = 0f,
    /** Shares of the picture blacked out from each side. */
    val cropLeft: Float = 0f, val cropTop: Float = 0f, val cropRight: Float = 0f, val cropBottom: Float = 0f,
)

/** One timed effect on a clip; several may overlap. */
data class Hit(val kind: String, val atMs: Long, val lengthMs: Long = 300, val strength: Float = 1f)

val HITS = listOf("shake" to "Shake hit", "punch" to "Punch in", "flash" to "Flash hit", "whip" to "Whip", "glitch" to "Glitch", "zoomblur" to "Zoom blur", "motionblur" to "Motion blur")

/** The clip's keyframed position at [localMs]; holds the first and last keys outside them. */
fun Clip.keyAt(localMs: Long): ClipKey {
    if (keys.isEmpty()) return ClipKey(localMs)
    val next = keys.indexOfFirst { it.atMs > localMs }
    if (next == 0) return keys.first()
    if (next < 0) return keys.last()
    val a = keys[next - 1]
    val b = keys[next]
    val t = ease("0.42:0:0.58:1", (localMs - a.atMs).toFloat() / (b.atMs - a.atMs))
    fun mix(from: Float, to: Float) = from + (to - from) * t
    return ClipKey(
        localMs, mix(a.zoom, b.zoom), mix(a.x, b.x), mix(a.y, b.y), mix(a.turn, b.turn),
        mix(a.cropLeft, b.cropLeft), mix(a.cropTop, b.cropTop), mix(a.cropRight, b.cropRight), mix(a.cropBottom, b.cropBottom),
    )
}

/** Keys and hits together as one [Motion] at [localMs]. Hits die away over their length. */
fun Clip.movedAt(localMs: Long): Motion {
    val key = keyAt(localMs)
    var dx = key.x / 2f
    var dy = -key.y / 2f
    var scale = key.zoom
    var turn = key.turn
    var white = 0f
    hits.forEach { hit ->
        val into = localMs - hit.atMs
        if (into < 0 || into >= hit.lengthMs) return@forEach
        val left = 1f - into.toFloat() / hit.lengthMs
        val power = hit.strength * left * left
        val s = into / 1000f
        fun wave(perSecond: Float) = kotlin.math.sin(2 * Math.PI.toFloat() * perSecond * s + 1f)
        when (hit.kind) {
            "shake" -> { dx += 0.06f * power * wave(11f); dy += 0.04f * power * wave(17f); scale *= 1f + 0.14f * power }
            "punch" -> scale *= 1f + 0.25f * power
            "flash" -> white = maxOf(white, power.coerceAtMost(1f))
            "whip" -> { dx += 0.6f * power; scale *= 1f + 0.1f * power }
            "glitch" -> {
                val step = into / 40
                dx += 0.07f * hit.strength * (step * 7 % 5 - 2) / 2f
                scale *= 1f + 0.08f * hit.strength
            }
        }
    }
    return Motion(dx, dy, scale, turn, white)
}
