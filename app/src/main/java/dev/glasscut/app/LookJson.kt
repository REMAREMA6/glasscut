package dev.glasscut.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private fun JSONObject.f(key: String, otherwise: Float = 0f) = optDouble(key, otherwise.toDouble()).toFloat()

fun lookJson(look: Look): JSONObject = JSONObject().also { o ->
    val plain = Look()
    look.sliders().forEach { (name, value, _) -> if (value != 0f) o.put(name, value.toDouble()) }
    if (look.blurAngle != 0f) o.put("blurAngle", look.blurAngle.toDouble())
    if (look.curve != plain.curve) o.put("curve", JSONArray(look.curve.map { it.toDouble() }))
    if (look.shadowColor != NEUTRAL) o.put("shadowColor", look.shadowColor)
    if (look.midColor != NEUTRAL) o.put("midColor", look.midColor)
    if (look.highColor != NEUTRAL) o.put("highColor", look.highColor)
}

fun readLook(o: JSONObject): Look {
    var look = Look(
        curve = o.optJSONArray("curve")?.takeIf { it.length() == 5 }
            ?.let { a -> List(5) { a.getDouble(it).toFloat() } } ?: STRAIGHT,
        shadowColor = o.optString("shadowColor", NEUTRAL), midColor = o.optString("midColor", NEUTRAL),
        highColor = o.optString("highColor", NEUTRAL),
    )
    (Look().sliders().map { it.first } + "blurAngle").forEach { if (o.has(it)) look = look.with(it, o.f(it)) }
    return look
}

/** A look given either in full or as the name of a preset. */
fun lookOf(value: Any?, presets: Map<String, Look>): Look = when (value) {
    is JSONObject -> readLook(value)
    is String -> presets[value] ?: Look()
    else -> Look()
}

fun maskJson(mask: Mask): JSONObject = JSONObject()
    .put("points", JSONArray(mask.points.map { JSONArray().put(it.first.toDouble()).put(it.second.toDouble()) }))
    .put("feather", mask.feather.toDouble()).put("invert", mask.invert)
    .put("keys", JSONArray(mask.keys.map {
        JSONObject().put("at", it.atMs).put("dx", it.dx.toDouble()).put("dy", it.dy.toDouble()).put("scale", it.scale.toDouble())
    }))

fun readMask(o: JSONObject?): Mask? {
    if (o == null) return null
    val points = o.optJSONArray("points") ?: return null
    val keys = o.optJSONArray("keys")
    return Mask(
        List(points.length()) {
            val p = points.getJSONArray(it)
            p.getDouble(0).toFloat() to p.getDouble(1).toFloat()
        },
        o.f("feather", 0.02f), o.optBoolean("invert"),
        List(keys?.length() ?: 0) {
            val k = keys!!.getJSONObject(it)
            MaskKey(k.getLong("at"), k.f("dx"), k.f("dy"), k.f("scale", 1f))
        }.sortedBy { it.atMs },
    )
}

/** The owner's saved looks, by name. */
object Presets {
    private fun file(context: Context) = File(context.filesDir, "presets.json")

    fun all(context: Context): Map<String, Look> = runCatching {
        val o = JSONObject(file(context).readText())
        o.keys().asSequence().toList().sorted().associateWith { readLook(o.getJSONObject(it)) }
    }.getOrDefault(emptyMap())

    fun save(context: Context, name: String, look: Look) = write(context, all(context) + (name to look))

    private fun write(context: Context, looks: Map<String, Look>) {
        val o = JSONObject()
        looks.forEach { (name, look) -> o.put(name, lookJson(look)) }
        file(context).writeText(o.toString())
    }

    /** The names in a project's own "presets" object, over the ones saved on the phone. */
    fun known(context: Context?, project: JSONObject): Map<String, Look> {
        val own = project.optJSONObject("presets")
        return (context?.let(::all).orEmpty()) +
            own?.keys()?.asSequence()?.associateWith { readLook(own.getJSONObject(it)) }.orEmpty()
    }
}
