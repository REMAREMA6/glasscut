package dev.glasscut.app

/** A 3D colour table: [size] steps per channel, red changing fastest, colours from 0 to 1. */
class Lut(val size: Int, private val table: FloatArray) {
    /** The table as media3 takes it: packed colours indexed by red, green and blue. */
    fun cube(): Array<Array<IntArray>> = Array(size) { r ->
        Array(size) { g ->
            IntArray(size) { b ->
                val i = (r + size * (g + size * b)) * 3
                pack(table[i] * 255f, table[i + 1] * 255f, table[i + 2] * 255f)
            }
        }
    }

    /** Grades [pixels] in place, blending between the nearest entries. */
    fun apply(pixels: IntArray) {
        val top = size - 1
        val out = FloatArray(3)
        for (n in pixels.indices) {
            val p = pixels[n]
            val r = (p shr 16 and 0xFF) * top / 255f
            val g = (p shr 8 and 0xFF) * top / 255f
            val b = (p and 0xFF) * top / 255f
            val r0 = r.toInt().coerceAtMost(top - 1)
            val g0 = g.toInt().coerceAtMost(top - 1)
            val b0 = b.toInt().coerceAtMost(top - 1)
            out.fill(0f)
            for (corner in 0..7) {
                val dr = corner and 1
                val dg = corner shr 1 and 1
                val db = corner shr 2
                val weight = (if (dr == 1) r - r0 else 1 - (r - r0)) *
                    (if (dg == 1) g - g0 else 1 - (g - g0)) * (if (db == 1) b - b0 else 1 - (b - b0))
                val i = (r0 + dr + size * (g0 + dg + size * (b0 + db))) * 3
                for (c in 0..2) out[c] += table[i + c] * weight
            }
            pixels[n] = (p and 0xFF000000.toInt()) or (pack(out[0] * 255f, out[1] * 255f, out[2] * 255f) and 0xFFFFFF)
        }
    }

    private fun pack(r: Float, g: Float, b: Float): Int {
        fun v(x: Float) = (x + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (v(r) shl 16) or (v(g) shl 8) or v(b)
    }
}

/** Reads the text of a .cube file, or null if it is not a 3D one. */
fun parseCube(text: String): Lut? {
    var size = 0
    val values = ArrayList<Float>()
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        val parts = line.split(Regex("\\s+"))
        if (parts[0] == "LUT_3D_SIZE") size = parts.getOrNull(1)?.toIntOrNull() ?: return null
        else if (parts[0][0].isLetter()) continue
        else {
            if (parts.size != 3) return null
            parts.forEach { values.add(it.toFloatOrNull() ?: return null) }
        }
    }
    if (size !in 2..65 || values.size != size * size * size * 3) return null
    return Lut(size, values.toFloatArray())
}
