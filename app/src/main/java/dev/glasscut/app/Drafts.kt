package dev.glasscut.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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

    fun delete(context: Context, id: String) { file(context, id).delete() }

    /** Newest first. A damaged file is left out rather than crashing the home screen. */
    fun list(context: Context): List<Draft> =
        folder(context).listFiles { f -> f.extension == "json" }.orEmpty()
            .sortedByDescending { it.lastModified() }
            .mapNotNull { f ->
                runCatching {
                    Draft(f.nameWithoutExtension, f.lastModified(), fromJson(JSONObject(f.readText())))
                }.getOrNull()
            }

    private fun toJson(t: Timeline) = JSONObject()
        .put("nextId", t.nextId).put("ratio", t.ratio).put("resolution", t.resolution)
        .put("beats", JSONArray(t.beats)).put("music", t.music ?: "").put("fps", t.fps).put("bitrate", t.bitrateMbps.toDouble())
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
        }))

    private fun JSONObject.float(key: String) = getDouble(key).toFloat()

    private fun fromJson(o: JSONObject): Timeline {
        val array = o.getJSONArray("clips")
        val clips = List(array.length()) { i ->
            val c = array.getJSONObject(i)
            Clip(
                c.getLong("id"), c.getString("uri"), c.getLong("source"), c.getLong("start"),
                c.getLong("end"), c.float("speed"), c.getBoolean("muted"), c.float("volume"),
                c.getString("filter"), c.float("brightness"), c.float("contrast"),
                c.float("saturation"), c.getInt("rotation"), c.getBoolean("flipped"),
                c.getBoolean("fade"), c.getString("text"), c.float("cropLeft"), c.float("cropTop"),
                c.float("cropRight"), c.float("cropBottom"), c.getBoolean("zoom"),
                c.getBoolean("soundFade"), c.optDouble("pitch", 1.0).toFloat(),
                c.optJSONArray("curve")?.let { a -> List(a.length()) { a.getDouble(it).toFloat() } }.orEmpty(),
                c.optInt("textSize", 1), c.optString("textPlace", "middle"),
                c.optString("textColor", "white"), c.optBoolean("textFadeIn"),
            )
        }
        return Timeline(
            clips, o.getLong("nextId"), o.getString("ratio"), o.getInt("resolution"),
            o.getString("music").ifEmpty { null }, o.getInt("fps"), o.float("bitrate"),
            o.optJSONArray("beats")?.let { a -> List(a.length()) { a.getLong(it) } }.orEmpty(),
        )
    }
}
