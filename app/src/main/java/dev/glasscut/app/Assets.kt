package dev.glasscut.app

import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Which folder a file of this name belongs in, or null if it is not an asset GlassCut can use. */
fun assetFolder(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
    "cube" -> "luts"
    "ttf", "otf" -> "fonts"
    "png", "webp", "jpg", "jpeg", "gif" -> "stickers"
    else -> null
}

private const val MOST = 40L * 1024 * 1024

/**
 * Copies a font, sticker or LUT, or every one inside a zip, into its folder under [root].
 * Returns the files added. Names are made here, so a zip cannot write anywhere else.
 */
fun addAssets(root: File, name: String, input: InputStream): List<File> {
    val added = mutableListOf<File>()
    fun keep(entry: String, source: InputStream) {
        val kind = assetFolder(entry) ?: return
        val folder = File(root, kind).apply { mkdirs() }
        val file = File(folder, "${System.nanoTime()}.${entry.substringAfterLast('.').lowercase()}")
        var total = 0L
        file.outputStream().use { out ->
            val buffer = ByteArray(65536)
            while (total <= MOST) {
                val n = source.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                total += n
            }
        }
        val usable = total in 1..MOST && (kind != "luts" || parseCube(file.readText()) != null)
        if (usable) added += file else file.delete()
    }
    if (name.lowercase().endsWith(".zip")) {
        ZipInputStream(input).use { zip ->
            while (added.size < 200) {
                val entry = zip.nextEntry ?: break
                val leaf = entry.name.substringAfterLast('/')
                if (!entry.isDirectory && !leaf.startsWith(".")) keep(leaf, zip)
            }
        }
    } else keep(name, input)
    return added
}
