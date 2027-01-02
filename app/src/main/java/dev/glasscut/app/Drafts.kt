package dev.glasscut.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A saved project: one small JSON file, rewritten after every edit. */
data class Draft(val id: String, val savedAt: Long, val timeline: Timeline)

object Drafts {
    private fun folder(context: Context) = File(context.filesDir, "drafts").apply { mkdirs() }
    private fun file(context: Context, id: String) = File(folder(context), "$id.json")

    fun save(context: Context, id: String, timeline: Timeline) {
        if (timeline.clips.isEmpty()) return delete(context, id)
        val part = File(folder(context), "$id.part")
        part.writeText(toJson(timeline).toString())
        part.renameTo(file(context, id))
    }

    fun delete(context: Context, id: String) {
        file(context, id).delete()
        original(context, id).delete()
    }

    /** The project as it was opened, kept to tell what was changed by hand. */
    private fun original(context: Context, id: String) = File(folder(context), "$id.orig")

    /**
     * Writes project.json and changes.txt only: files are listed by name and size instead of packed.
     */
    fun sendBack(context: Context, id: String?, timeline: Timeline, out: OutputStream) {
        val now = toJson(timeline)
        val kept = id?.let { original(context, it) }?.takeIf { it.exists() }
        val changes = if (kept == null) listOf("This project was made on the phone, so there is nothing to compare with.")
        else changes(JSONObject(kept.readText()), now)
        val files = JSONObject()
        // Only the names of files go out, never where they sit on the phone.
        fun short(o: Any?): Any? = when (o) {
            is JSONObject -> JSONObject().also { n -> o.keys().forEach { n.put(it, short(o.get(it))) } }
            is JSONArray -> JSONArray().also { n -> for (i in 0 until o.length()) n.put(short(o.get(i))) }
            is String -> if (o.startsWith("file:") || o.startsWith("content:") || o.startsWith("picture:")) {
                val uri = Uri.parse(o.removePrefix("picture:"))
                val name = uri.lastPathSegment.orEmpty()
                val size = runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")!!.use { it.length }
                }.getOrDefault(-1L)
                files.put(name, size)
                if (o.startsWith("picture:")) "picture:$name" else name
            } else o
            else -> o
        }
        val portable = (short(now) as JSONObject).put("files", files)
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("project.json"))
            zip.write(portable.toString().toByteArray())
            zip.putNextEntry(ZipEntry("changes.txt"))
            zip.write((changes.joinToString("\n").ifEmpty { "Nothing was changed." } + "\n").toByteArray())
        }
    }

    /** One line for each thing added, removed, reordered or altered. Items are matched by id. */
    fun changes(before: JSONObject, after: JSONObject): List<String> = buildList {
        val lists = listOf("clips" to "clip", "titles" to "text", "sounds" to "sound", "layers" to "layer",
            "adjustments" to "adjustment")
        fun items(o: JSONObject, key: String): Map<Long, JSONObject> {
            val array = o.optJSONArray(key) ?: return emptyMap()
            return (0 until array.length()).map { array.getJSONObject(it) }.associateByTo(LinkedHashMap()) { it.getLong("id") }
        }
        fun shown(value: Any?) = value.toString().let {
            if (it.startsWith("file:") || it.startsWith("content:")) it.substringAfterLast('/') else it
        }
        fun differ(name: String, a: JSONObject, b: JSONObject, skip: Set<String>) {
            (a.keys().asSequence() + b.keys().asSequence()).toSortedSet().forEach { key ->
                if (key in skip) return@forEach
                val x = shown(a.opt(key))
                val y = shown(b.opt(key))
                if (x != y) add("$name: $key $x -> $y")
            }
        }
        for ((key, word) in lists) {
            val a = items(before, key)
            val b = items(after, key)
            a.keys.filter { it !in b }.forEach { add("$word $it: removed") }
            b.keys.filter { it !in a }.forEach { add("$word $it: added ${b.getValue(it)}") }
            a.keys.filter { it in b }.forEach { differ("$word $it", a.getValue(it), b.getValue(it), setOf("id")) }
            val stayed = a.keys.filter { it in b }
            val order = b.keys.filter { it in a }
            if (key == "clips" && stayed != order) add("clips reordered: $stayed -> $order")
        }
        differ("project", before, after, lists.map { it.first }.toSet() + "nextId")
    }

    private fun templateFolder(context: Context) = File(context.filesDir, "templates").apply { mkdirs() }

    fun saveTemplate(context: Context, timeline: Timeline) {
        File(templateFolder(context), "template_${System.currentTimeMillis()}.json")
            .writeText(toJson(timeline).toString())
    }

    /** Newest first. */
    fun templates(context: Context): List<Draft> =
        templateFolder(context).listFiles { f -> f.extension == "json" }.orEmpty()
            .sortedByDescending { it.lastModified() }
            .mapNotNull { f ->
                runCatching {
                    Draft(f.nameWithoutExtension, f.lastModified(), fromJson(JSONObject(f.readText())))
                }.getOrNull()
            }

    fun deleteTemplate(context: Context, id: String) { File(templateFolder(context), "$id.json").delete() }

    /** Newest first. A damaged file is left out rather than crashing the home screen. */
    fun list(context: Context): List<Draft> =
        folder(context).listFiles { f -> f.extension == "json" }.orEmpty()
            .sortedByDescending { it.lastModified() }
            .mapNotNull { f ->
                runCatching {
                    Draft(f.nameWithoutExtension, f.lastModified(), fromJson(JSONObject(f.readText())))
                }.getOrNull()
            }

    /**
     * Writes one file holding the project and every video and sound it uses. With a [password] the
     * file is encrypted; after [expiresAt] (clock milliseconds, 0 for never) it will not open.
     */
    fun pack(context: Context, timeline: Timeline, out: OutputStream, password: String = "", expiresAt: Long = 0) {
        val sink = if (password.isEmpty()) out else Lock.seal(out, password)
        val names = LinkedHashMap<String, String>()
        val used = timeline.clips.map { it.uri } + listOfNotNull(timeline.music) + timeline.sounds.map { it.uri } +
            timeline.layers.map { it.uri }.filterNot { it.startsWith("sticker:") } +
            (timeline.clips.flatMap { listOf(it.lut, it.font) } + timeline.titles.map { it.font }).filter { it.isNotEmpty() } + listOfNotNull(backgroundUri(timeline.background))
        used.forEach {
            names.getOrPut(it) { "media_${names.size}" }
        }
        val portable = timeline.copy(
            clips = timeline.clips.map { it.copy(uri = names.getValue(it.uri), lut = names[it.lut] ?: "", font = names[it.font] ?: "") },
            background = backgroundUri(timeline.background)?.let { "picture:" + names.getValue(it) } ?: timeline.background,
            music = timeline.music?.let { names.getValue(it) },
            layers = timeline.layers.map { it.copy(uri = names[it.uri] ?: it.uri) },
            titles = timeline.titles.map { it.copy(font = names[it.font] ?: "") },
            sounds = timeline.sounds.map { it.copy(uri = names.getValue(it.uri)) },
        )
        ZipOutputStream(sink).use { zip ->
            zip.putNextEntry(ZipEntry("project.json"))
            zip.write(toJson(portable).put("expires", expiresAt).toString().toByteArray())
            names.forEach { (uri, name) ->
                zip.putNextEntry(ZipEntry(name))
                requireNotNull(context.contentResolver.openInputStream(Uri.parse(uri))).use { it.copyTo(zip) }
            }
        }
    }

    /** Reads a file made by [pack] into a new draft. */
    fun unpack(context: Context, source: InputStream, password: String = ""): Draft {
        val input = Lock.open(source, password)
        val id = "project_${System.currentTimeMillis()}"
        val media = File(context.filesDir, "media_$id").apply { mkdirs() }
        var json: String? = null
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "project.json") {
                    json = zip.readBytes().decodeToString()
                    val expires = JSONObject(json!!).optLong("expires")
                    if (expires in 1 until System.currentTimeMillis()) throw Expired()
                }
                // Only the names pack() writes, so a crafted file cannot write elsewhere.
                else if (entry.name.matches(Regex("media_\\d+"))) {
                    File(media, entry.name).outputStream().use { zip.copyTo(it) }
                }
            }
        }
        val portable = fromJson(JSONObject(requireNotNull(json) { "Not a GlassCut project" }), context)
        fun local(name: String) = Uri.fromFile(File(media, name).also { require(it.exists()) }).toString()
        val timeline = portable.copy(
            clips = portable.clips.map {
                it.copy(
                    uri = local(it.uri), lut = if (it.lut.isEmpty()) "" else local(it.lut),
                    font = if (it.font.isEmpty()) "" else local(it.font),
                )
            },
            background = backgroundUri(portable.background)?.let { "picture:" + local(it) } ?: portable.background,
            music = portable.music?.let(::local),
            layers = portable.layers.map {
                if (it.uri.startsWith("sticker:")) it else it.copy(uri = local(it.uri))
            },
            sounds = portable.sounds.map { it.copy(uri = local(it.uri)) },
            titles = portable.titles.map { it.copy(font = if (it.font.isEmpty()) "" else local(it.font)) },
        )
        save(context, id, timeline)
        original(context, id).writeText(toJson(timeline).toString())
        return Draft(id, System.currentTimeMillis(), timeline)
    }

    private fun toJson(t: Timeline) = JSONObject()
        .put("mainTrack", t.mainTrack).put("background", t.background).put("nextId", t.nextId).put("ratio", t.ratio).put("resolution", t.resolution)
        .put("beats", JSONArray(t.beats))
        .put("sounds", JSONArray(t.sounds.map { s ->
            JSONObject().put("id", s.id).put("uri", s.uri).put("name", s.name)
                .put("start", s.startMs).put("length", s.durationMs).put("from", s.fromMs)
                .put("bass", s.eq.bass.toDouble()).put("mid", s.eq.mid.toDouble()).put("treble", s.eq.treble.toDouble())
                .put("reverb", s.eq.reverb.toDouble()).put("voice", s.voice).put("duck", s.duck.toDouble()).put("track", s.track)
                .put("volume", s.volume.toDouble()).put("fadeIn", s.fadeInMs).put("fadeOut", s.fadeOutMs)
                .put("points", JSONArray(s.points.map { JSONArray().put(it.first).put(it.second.toDouble()) }))
        }))
        .put("titles", JSONArray(t.titles.map { x ->
            JSONObject().put("id", x.id).put("text", x.text).put("start", x.startMs).put("length", x.durationMs)
                .put("x", x.x.toDouble()).put("y", x.y.toDouble()).put("size", x.size.toDouble())
                .put("color", x.color).put("outline", x.outline.toDouble()).put("glow", x.glow.toDouble())
                .put("shadow", x.shadow).put("spacing", x.spacing.toDouble()).put("anim", x.anim).put("font", x.font).put("track", x.track)
        }))
        .put("layers", JSONArray(t.layers.map { l ->
            JSONObject()
                .put("id", l.id).put("uri", l.uri).put("video", l.isVideo).put("start", l.startMs)
                .put("length", l.durationMs).put("x", l.x.toDouble()).put("y", l.y.toDouble())
                .put("scale", l.scale.toDouble()).put("opacity", l.opacity.toDouble())
                .put("mask", l.mask).put("chroma", l.chroma).put("turn", l.turn.toDouble()).put("curve", l.curve).put("blend", l.blend)
                .put("track", l.track).put("from", l.fromMs)
                .put("keys", JSONArray(l.keys.map { k ->
                    JSONObject().put("at", k.atMs).put("x", k.x.toDouble()).put("y", k.y.toDouble())
                        .put("scale", k.scale.toDouble()).put("turn", k.turn.toDouble()).put("opacity", k.opacity.toDouble())
                }))
        })).put("music", t.music ?: "").put("musicVolume", t.musicVolume.toDouble()).put("musicFrom", t.musicFromMs)
        .put("musicFadeIn", t.musicFadeInMs).put("musicFadeOut", t.musicFadeOutMs).put("fps", t.fps).put("bitrate", t.bitrateMbps.toDouble())
        .put("adjustments", JSONArray(t.adjustments.map { a ->
            JSONObject().put("id", a.id).put("start", a.startMs).put("length", a.durationMs).put("track", a.track)
                .put("look", lookJson(a.look)).also { o -> a.mask?.let { o.put("mask", maskJson(it)) } }
        }))
        .put("clips", JSONArray(t.clips.map { c ->
            JSONObject()
                .put("id", c.id).put("uri", c.uri).put("source", c.sourceDurationMs)
                .put("start", c.startMs).put("end", c.endMs).put("speed", c.speed.toDouble())
                .put("muted", c.muted).put("volume", c.volume.toDouble()).put("filter", c.filter)
                .put("brightness", c.brightness.toDouble()).put("contrast", c.contrast.toDouble())
                .put("saturation", c.saturation.toDouble()).put("rotation", c.rotation)
                .put("flipped", c.flipped).put("fade", c.fade).put("text", c.text)
                .put("cropLeft", c.cropLeft.toDouble()).put("cropTop", c.cropTop.toDouble())
                .put("cropRight", c.cropRight.toDouble()).put("cropBottom", c.cropBottom.toDouble())
                .put("zoom", c.zoom).put("soundFade", c.soundFade)
                .put("pitch", c.pitch.toDouble()).put("curve", JSONArray(c.curve.map { it.toDouble() }))
                .put("textSize", c.textSize).put("textPlace", c.textPlace)
                .put("textColor", c.textColor).put("textFadeIn", c.textFadeIn)
                .put("transition", c.transition).put("effect", c.effect).put("area", c.area)
                .put("areaX", c.areaX.toDouble()).put("areaY", c.areaY.toDouble()).put("areaSize", c.areaSize.toDouble()).put("lut", c.lut).put("denoise", c.denoise).put("font", c.font).put("transitionMs", c.transitionMs)
                .put("volumePoints", JSONArray(c.volumePoints.map { JSONArray().put(it.first).put(it.second.toDouble()) }))
                .put("keys", JSONArray(c.keys.map { k ->
                    JSONObject().put("at", k.atMs).put("zoom", k.zoom.toDouble()).put("x", k.x.toDouble())
                        .put("y", k.y.toDouble()).put("turn", k.turn.toDouble())
                        .put("cropLeft", k.cropLeft.toDouble()).put("cropTop", k.cropTop.toDouble())
                        .put("cropRight", k.cropRight.toDouble()).put("cropBottom", k.cropBottom.toDouble())
                }))
                .put("look", lookJson(c.look)).also { o -> c.mask?.let { o.put("mask", maskJson(it)) } }
                .put("curvePoints", JSONArray(c.curvePoints.map { JSONArray().put(it.first.toDouble()).put(it.second.toDouble()) }))
                .put("bass", c.eq.bass.toDouble()).put("mid", c.eq.mid.toDouble()).put("treble", c.eq.treble.toDouble())
                .put("reverb", c.eq.reverb.toDouble()).put("voice", c.voice)
                .put("hits", JSONArray(c.hits.map { h ->
                    JSONObject().put("kind", h.kind).put("at", h.atMs).put("length", h.lengthMs)
                        .put("strength", h.strength.toDouble())
                }))
        }))

    private fun JSONObject.float(key: String) = getDouble(key).toFloat()

    private fun readLayers(array: JSONArray?): List<Layer> = List(array?.length() ?: 0) { i ->
        val l = array!!.getJSONObject(i)
        val keys = l.optJSONArray("keys") ?: JSONArray()
        Layer(
            l.getLong("id"), l.getString("uri"), l.optBoolean("video"), l.getLong("start"),
            l.getLong("length"), l.num("x"), l.num("y"), l.num("scale", 0.4), l.num("opacity", 1.0),
            l.optString("mask", "none"), l.optString("chroma", "none"),
            List(keys.length()) {
                val k = keys.getJSONObject(it)
                Key(
                    k.getLong("at"), k.float("x"), k.float("y"), k.float("scale"),
                    k.optDouble("turn", 0.0).toFloat(), k.optDouble("opacity", 1.0).toFloat(),
                )
            },
            l.optDouble("turn", 0.0).toFloat(), l.optString("curve", LINEAR), l.optString("blend", "normal"),
            l.optInt("track"), l.optLong("from"),
        )
    }

    private fun readSounds(array: JSONArray?): List<Sound> = List(array?.length() ?: 0) { i ->
        val s = array!!.getJSONObject(i)
        Sound(
            s.getLong("id"), s.getString("uri"), s.optString("name", "Sound"), s.getLong("start"), s.getLong("length"),
            s.optLong("from"), s.optDouble("volume", 1.0).toFloat(), s.optLong("fadeIn"), s.optLong("fadeOut"),
            readPoints(s.optJSONArray("points")),
            readEq(s), s.optBoolean("voice"), s.num("duck", 1.0).coerceIn(0f, 1f), s.optInt("track"),
        )
    }

    private fun readPoints(array: JSONArray?): List<Pair<Long, Float>> = List(array?.length() ?: 0) {
        val point = array!!.getJSONArray(it)
        point.getLong(0) to point.getDouble(1).toFloat()
    }.sortedBy { it.first }

    private fun <T> JSONArray?.objects(read: (JSONObject) -> T): List<T> =
        List(this?.length() ?: 0) { read(this!!.getJSONObject(it)) }

    private fun JSONObject.num(key: String, otherwise: Double = 0.0) = optDouble(key, otherwise).toFloat()

    private fun readTitles(array: JSONArray?) = array.objects { x ->
        Title(
            x.getLong("id"), x.getString("text"), x.getLong("start"), x.getLong("length"),
            x.num("x"), x.num("y"), x.num("size", 0.08), x.optString("color", "#FFFFFF"),
            x.num("outline"), x.num("glow"), x.optBoolean("shadow"), x.num("spacing"),
            x.optString("anim", "none"), x.optString("font", ""), x.optInt("track"),
        )
    }

    private fun readKeys(array: JSONArray?) = array.objects {
        ClipKey(
            it.getLong("at"), it.num("zoom", 1.0), it.num("x"), it.num("y"), it.num("turn"),
            it.num("cropLeft"), it.num("cropTop"), it.num("cropRight"), it.num("cropBottom"),
        )
    }.sortedBy { it.atMs }

    private fun readHits(array: JSONArray?) = array.objects {
        Hit(it.getString("kind"), it.getLong("at"), it.optLong("length", 300), it.num("strength", 1.0))
    }

    private fun readEq(o: JSONObject) =
        Eq(o.num("bass"), o.num("mid"), o.num("treble"), o.num("reverb").coerceIn(0f, 1f))

    private fun readCurvePoints(array: JSONArray?): List<Pair<Float, Float>> = List(array?.length() ?: 0) {
        val point = array!!.getJSONArray(it)
        point.getDouble(0).toFloat().coerceIn(0f, 1f) to point.getDouble(1).toFloat().coerceIn(0.1f, 10f)
    }.sortedBy { it.first }

    /** Only the ids, files and lengths are required, so a project written outside the app can be short. */
    private fun fromJson(o: JSONObject, context: Context? = null): Timeline {
        val presets = Presets.known(context, o)
        val clips = o.getJSONArray("clips").objects { c ->
            val source = c.getLong("source")
            Clip(
                c.getLong("id"), c.getString("uri"), source, c.optLong("start"),
                c.optLong("end", source), c.num("speed", 1.0), c.optBoolean("muted"), c.num("volume", 1.0),
                c.optString("filter", "none"), c.num("brightness"), c.num("contrast"),
                c.num("saturation"), c.optInt("rotation"), c.optBoolean("flipped"),
                c.optBoolean("fade"), c.optString("text"), c.num("cropLeft"), c.num("cropTop"),
                c.num("cropRight"), c.num("cropBottom"), c.optBoolean("zoom"),
                c.optBoolean("soundFade"), c.num("pitch", 1.0),
                c.optJSONArray("curve")?.let { a -> List(a.length()) { a.getDouble(it).toFloat() } }.orEmpty(),
                c.optInt("textSize", 1), c.optString("textPlace", "middle"),
                c.optString("textColor", "white"), c.optBoolean("textFadeIn"),
                c.optString("transition", "none"), c.optString("effect", "none"), c.optString("area", "none"),
                c.num("areaX", 0.5), c.num("areaY", 0.5), c.num("areaSize", 0.4),
                c.optString("lut"), c.optBoolean("denoise"), c.optString("font"),
                readKeys(c.optJSONArray("keys")), readHits(c.optJSONArray("hits")),
                c.optLong("transitionMs", TRANSITION_MS).coerceIn(100, 3000),
                readPoints(c.optJSONArray("volumePoints")),
                lookOf(c.opt("look"), presets), readMask(c.optJSONObject("mask")),
                readCurvePoints(c.optJSONArray("curvePoints")), readEq(c), c.optBoolean("voice"),
            )
        }
        val layers = readLayers(o.optJSONArray("layers"))
        val sounds = readSounds(o.optJSONArray("sounds"))
        val titles = readTitles(o.optJSONArray("titles"))
        val adjustments = o.optJSONArray("adjustments").objects { a ->
            Adjustment(
                a.getLong("id"), a.getLong("start"), a.getLong("length"), lookOf(a.opt("look"), presets),
                readMask(a.optJSONObject("mask")), a.optInt("track"),
            )
        }
        val used = clips.map { it.id } + layers.map { it.id } + sounds.map { it.id } + titles.map { it.id } +
            adjustments.map { it.id }
        return Timeline(
            clips, maxOf(o.optLong("nextId"), (used.maxOrNull() ?: 0) + 1),
            o.optString("ratio", "original"), o.optInt("resolution"),
            o.optString("music").ifEmpty { null }, o.optInt("fps"), o.num("bitrate"),
            o.optJSONArray("beats")?.let { a -> List(a.length()) { a.getLong(it) } }.orEmpty(),
            layers, sounds, o.optBoolean("mainTrack"), o.optString("background", "black"), titles,
            o.num("musicVolume", 1.0), o.optLong("musicFrom"), o.optLong("musicFadeIn"), o.optLong("musicFadeOut"),
            adjustments,
        )
    }
}
