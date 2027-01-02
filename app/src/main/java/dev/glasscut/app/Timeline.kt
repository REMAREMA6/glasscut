package dev.glasscut.app

/** One piece of a source video on the main track. Times are in source milliseconds. */
data class Clip(
    val id: Long,
    val uri: String,
    val sourceDurationMs: Long,
    val startMs: Long = 0,
    val endMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val muted: Boolean = false,
    val volume: Float = 1f,
    val filter: String = "none",
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val rotation: Int = 0,
    val flipped: Boolean = false,
    val fade: Boolean = false,
    val text: String = "",
    /** Share of the picture cut from each side, as seen after rotation. */
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 0f,
    val cropBottom: Float = 0f,
    val zoom: Boolean = false,
    val soundFade: Boolean = false,
    /** Voice pitch: 1 unchanged, below deeper, above higher. */
    val pitch: Float = 1f,
    /** Speed at evenly spaced points along the clip; empty means the single [speed]. */
    val curve: List<Float> = emptyList(),
    val textSize: Int = 1,
    val textPlace: String = "middle",
    val textColor: String = "white",
    val textFadeIn: Boolean = false,
    /** How this clip takes over from the one before it; see [TRANSITIONS]. */
    val transition: String = "none",
    /** A motion or light effect over the whole clip; see [EFFECT_NAMES]. */
    val effect: String = "none",
    /** Part of the picture that is hidden or enlarged: "mosaic", "blur" or "magnify". */
    val area: String = "none",
    /** Centre of that part as shares of the picture, and its height as a share of the picture's. */
    val areaX: Float = 0.5f,
    val areaY: Float = 0.5f,
    val areaSize: Float = 0.4f,
    /** A copied .cube colour table to grade with, or empty. */
    val lut: String = "",
    /** Takes steady hiss and hum out of the clip's sound. */
    val denoise: Boolean = false,
    /** An imported font file for the caption, or empty. */
    val font: String = "",
    /** Keyframed position, zoom and turn, and timed effects; times count from the clip's start. */
    val keys: List<ClipKey> = emptyList(),
    val hits: List<Hit> = emptyList(),
    /** How long [transition] lasts. */
    val transitionMs: Long = TRANSITION_MS,
    /** Volume of the clip's own sound over time, as (milliseconds into the clip, level). */
    val volumePoints: List<Pair<Long, Float>> = emptyList(),
    /** Colour and texture, limited to [mask] when there is one. */
    val look: Look = Look(),
    val mask: Mask? = null,
    /** Speed points as (place from 0 to 1, speed), anywhere along the clip; used instead of [curve]. */
    val curvePoints: List<Pair<Float, Float>> = emptyList(),
    val eq: Eq = Eq(),
    /** Its sound is speech, which ducking sounds make way for. */
    val voice: Boolean = false,
) {
    /** Stretches of the source that each play at one speed. */
    fun segments(): List<Segment> {
        val length = endMs - startMs
        if (curvePoints.size >= 2) return List(POINT_STEPS) { i ->
            Segment(
                startMs + length * i / POINT_STEPS,
                startMs + length * (i + 1) / POINT_STEPS,
                speedOn(curvePoints, (i + 0.5f) / POINT_STEPS),
            )
        }
        if (curve.size < 2) return listOf(Segment(startMs, endMs, speed))
        return List(STEPS) { i ->
            Segment(
                startMs + length * i / STEPS,
                startMs + length * (i + 1) / STEPS,
                curveAt(curve, (i + 0.5f) / STEPS),
            )
        }
    }

    /** How long the clip lasts on the timeline, after speed. */
    val durationMs: Long get() = segments().sumOf { it.durationMs }

    /** Source time shown [localMs] after the clip begins on the timeline. */
    fun sourceAt(localMs: Long): Long {
        var left = localMs
        for (s in segments()) {
            if (left < s.durationMs) return s.startMs + (left * s.speed).toLong()
            left -= s.durationMs
        }
        return endMs
    }

    /** The reverse of [sourceAt]. */
    fun localAt(sourceMs: Long): Long {
        var before = 0L
        for (s in segments()) {
            if (sourceMs < s.endMs) return before + ((sourceMs - s.startMs) / s.speed).toLong()
            before += s.durationMs
        }
        return before
    }

    fun speedAt(sourceMs: Long): Float = segments().let { all ->
        (all.firstOrNull { sourceMs < it.endMs } ?: all.last()).speed
    }

    /** The same clip cut to [from]..[to], keeping the shape of its speed curve over that part. */
    fun part(from: Long, to: Long): Clip {
        if (curvePoints.size >= 2) {
            val whole = (endMs - startMs).toFloat()
            val a = (from - startMs) / whole
            val b = (to - startMs) / whole
            val inside = curvePoints.filter { it.first > a && it.first < b }.map { (it.first - a) / (b - a) to it.second }
            return copy(
                startMs = from, endMs = to,
                curvePoints = listOf(0f to speedOn(curvePoints, a)) + inside + (1f to speedOn(curvePoints, b)),
            )
        }
        if (curve.size < 2) return copy(startMs = from, endMs = to)
        val length = (endMs - startMs).toFloat()
        val points = List(curve.size) { i ->
            val at = from + (to - from) * i / (curve.size - 1)
            curveAt(curve, (at - startMs) / length)
        }
        return copy(startMs = from, endMs = to, curve = points)
    }

    companion object { const val STEPS = 8; const val POINT_STEPS = 24 }
}

data class Segment(val startMs: Long, val endMs: Long, val speed: Float) {
    val durationMs: Long get() = ((endMs - startMs) / speed).toLong()
}

/** Speed at [at] (0 to 1) along a curve of points; the first and last hold outside them. */
fun speedOn(points: List<Pair<Float, Float>>, at: Float): Float {
    val next = points.indexOfFirst { it.first > at }
    if (next == 0) return points.first().second
    if (next < 0) return points.last().second
    val (a, from) = points[next - 1]
    val (b, to) = points[next]
    return from + (to - from) * (at - a) / (b - a)
}

/** Straight-line speed between points; [at] runs from 0 to 1. */
fun curveAt(points: List<Float>, at: Float): Float {
    val x = at.coerceIn(0f, 1f) * (points.size - 1)
    val i = x.toInt().coerceAtMost(points.size - 2)
    return points[i] + (points[i + 1] - points[i]) * (x - i)
}

/** A sound effect or voice recording, starting [startMs] into the timeline. */
data class Sound(
    val id: Long,
    val uri: String,
    val name: String,
    val startMs: Long,
    val durationMs: Long,
    /** Where in the file it starts playing. */
    val fromMs: Long = 0,
    val volume: Float = 1f,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    /** Volume over time as (milliseconds into the sound, level), multiplied with [volume]. */
    val points: List<Pair<Long, Float>> = emptyList(),
    val eq: Eq = Eq(),
    /** Its sound is speech, which ducking sounds make way for. */
    val voice: Boolean = false,
    /** Level to drop to while speech is heard; 1 does not duck. */
    val duck: Float = 1f,
    /** Timeline row, from 1; 0 takes the first free one. */
    val track: Int = 0,
) {
    fun levelAt(localMs: Long): Float {
        var level = volume
        if (fadeInMs > 0) level *= (localMs.toFloat() / fadeInMs).coerceIn(0f, 1f)
        if (fadeOutMs > 0) level *= ((durationMs - localMs).toFloat() / fadeOutMs).coerceIn(0f, 1f)
        level *= pointLevel(points, localMs)
        return level
    }
}

/** Immutable edit model, so undo and redo are just a list of past timelines. */
data class Timeline(
    val clips: List<Clip> = emptyList(),
    val nextId: Long = 1,
    /** Canvas shape: "original", "9:16", "1:1" or "16:9". */
    val ratio: String = "original",
    /** Short side of the export in pixels, 0 keeps the first clip's size. */
    val resolution: Int = 0,
    val music: String? = null,
    /** Export frame rate and video bitrate; 0 leaves them to the source and encoder. */
    val fps: Int = 0,
    val bitrateMbps: Float = 0f,
    /** Marked beats, in timeline milliseconds, in order. */
    val beats: List<Long> = emptyList(),
    /** Drawn over the main track, later ones on top. */
    val layers: List<Layer> = emptyList(),
    /** Played over the video and music. */
    val sounds: List<Sound> = emptyList(),
    /** Main track mode: layers and sounds stay with the moment of video they were placed on. */
    val mainTrack: Boolean = false,
    /** What fills the canvas around a picture of another shape; see [BACKGROUNDS]. */
    val background: String = "black",
    val titles: List<Title> = emptyList(),
    /** How the music is played; it repeats from the start of the file once it runs out. */
    val musicVolume: Float = 1f,
    val musicFromMs: Long = 0,
    val musicFadeInMs: Long = 0,
    val musicFadeOutMs: Long = 0,
    val adjustments: List<Adjustment> = emptyList(),
) {
    fun addAdjustment(startMs: Long, lengthMs: Long): Timeline =
        copy(adjustments = adjustments + Adjustment(nextId, startMs, lengthMs), nextId = nextId + 1)

    /**
     * Sets a timed item's start and length, keeping inside what its file holds. Moving the front edge
     * of a sound or video overlay starts it later in its file, so what is heard or seen stays in time.
     */
    fun retime(id: Long, startMs: Long, lengthMs: Long): Timeline {
        val start = startMs.coerceAtLeast(0)
        val length = lengthMs.coerceAtLeast(MIN_MS)
        fun trimmedBy(oldStart: Long, oldLength: Long) =
            if (start + length == oldStart + oldLength) start - oldStart else 0L
        return copy(
            sounds = sounds.map {
                if (it.id != id) it else it.copy(
                    startMs = start, durationMs = length, fromMs = (it.fromMs + trimmedBy(it.startMs, it.durationMs)).coerceAtLeast(0),
                )
            },
            titles = titles.map { if (it.id == id) it.copy(startMs = start, durationMs = length) else it },
            layers = layers.map {
                if (it.id != id) it else it.copy(
                    startMs = start, durationMs = length,
                    fromMs = if (it.isVideo) (it.fromMs + trimmedBy(it.startMs, it.durationMs)).coerceAtLeast(0) else 0,
                )
            },
            adjustments = adjustments.map { if (it.id == id) it.copy(startMs = start, durationMs = length) else it },
        )
    }

    /** The music as a sound over the whole video, or null when it plays untouched. */
    fun musicSound(): Sound? {
        val uri = music ?: return null
        if (musicVolume == 1f && musicFromMs == 0L && musicFadeInMs == 0L && musicFadeOutMs == 0L) return null
        return Sound(0, uri, "Music", 0, durationMs, musicFromMs, musicVolume, musicFadeInMs, musicFadeOutMs)
    }

    /** Cuts a sound in two at [atMs] on the timeline; both halves keep what was heard. */
    fun splitSound(id: Long, atMs: Long): Timeline {
        val sound = sounds.firstOrNull { it.id == id } ?: return this
        val cut = atMs - sound.startMs
        if (cut < 100 || sound.durationMs - cut < 100) return this
        // The volume at the cut becomes a point of both halves, so a ramp across it is unchanged.
        val points = sound.points
        val here = if (points.isEmpty()) null else Sound(0, "", "", 0, sound.durationMs, points = points).levelAt(cut)
        val first = sound.copy(
            durationMs = cut, fadeOutMs = 0,
            points = if (here == null) points else points.filter { it.first < cut } + (cut to here),
        )
        val second = sound.copy(
            id = nextId, startMs = atMs, fromMs = sound.fromMs + cut, durationMs = sound.durationMs - cut, fadeInMs = 0,
            points = if (here == null) points
            else listOf(0L to here) + points.filter { it.first > cut }.map { it.first - cut to it.second },
        )
        return copy(sounds = sounds.flatMap { if (it.id == id) listOf(first, second) else listOf(it) }, nextId = nextId + 1)
    }

    fun addSound(uri: String, name: String, startMs: Long, lengthMs: Long): Timeline =
        copy(sounds = sounds + Sound(nextId, uri, name, startMs, lengthMs), nextId = nextId + 1)

    fun removeSound(id: Long): Timeline = copy(sounds = sounds.filterNot { it.id == id })

    fun addLayer(uri: String, isVideo: Boolean, startMs: Long, lengthMs: Long): Timeline =
        copy(layers = layers + Layer(nextId, uri, isVideo, startMs, lengthMs), nextId = nextId + 1)

    fun updateLayer(id: Long, change: (Layer) -> Layer): Timeline =
        copy(layers = layers.map { if (it.id == id) change(it) else it })

    fun removeLayer(id: Long): Timeline = copy(layers = layers.filterNot { it.id == id })

    val durationMs: Long get() = clips.sumOf { it.durationMs }

    fun add(uri: String, sourceDurationMs: Long): Timeline =
        copy(clips = clips + Clip(nextId, uri, sourceDurationMs), nextId = nextId + 1)

    fun insertAfter(id: Long, uri: String, durationMs: Long): Timeline {
        val i = clips.indexOfFirst { it.id == id }
        if (i < 0) return this
        val list = clips.toMutableList().apply { add(i + 1, Clip(nextId, uri, durationMs)) }
        return copy(clips = list, nextId = nextId + 1)
    }

    /** How dark the fade makes the picture at [positionMs]: 0 clear, 1 black. */
    fun fadeAt(positionMs: Long): Float {
        val i = indexAt(positionMs)
        if (i < 0 || !clips[i].fade) return 0f
        return fadeDarkness(positionMs - startOf(i), clips[i].durationMs)
    }

    /** The transition showing at [positionMs], or null when the picture is just the clip. */
    fun transitionAt(positionMs: Long): Transition? {
        val i = indexAt(positionMs)
        return if (i < 0) null else transitionIn(i, positionMs - startOf(i))
    }

    /** [transitionAt] for a moment [localMs] into the clip at [index]. */
    fun transitionIn(index: Int, localMs: Long): Transition? {
        val clip = clips[index]
        val kind = clip.transition
        if (index > 0 && kind != "none") {
            val length = if (kind in DIPS) clip.transitionMs / 2 else clip.transitionMs
            if (localMs < length) {
                return Transition(kind, (localMs.toFloat() / length).coerceIn(0f, 1f), index - 1)
            }
        }
        // A dip starts before the cut: the outgoing clip goes to the colour first.
        val after = clips.getOrNull(index + 1)
        val next = after?.transition
        val left = clip.durationMs - localMs
        val half = (after?.transitionMs ?: TRANSITION_MS) / 2
        if (next != null && next in DIPS && left < half) {
            return Transition(next, (left.toFloat() / half).coerceIn(0f, 1f), index)
        }
        return null
    }

    /** Timeline time at which the clip at [index] begins. */
    fun startOf(index: Int): Long = clips.take(index).sumOf { it.durationMs }

    /** Which clip is under [positionMs], or -1 when empty. */
    fun indexAt(positionMs: Long): Int {
        var end = 0L
        clips.forEachIndexed { i, clip ->
            end += clip.durationMs
            if (positionMs < end) return i
        }
        return clips.lastIndex
    }

    private fun sourceTimeAt(index: Int, positionMs: Long): Long {
        val clip = clips[index]
        return clip.sourceAt(positionMs - startOf(index))
    }

    private fun canCut(clip: Clip, sourceMs: Long) =
        sourceMs - clip.startMs >= MIN_MS && clip.endMs - sourceMs >= MIN_MS

    fun split(positionMs: Long): Timeline {
        val i = indexAt(positionMs)
        if (i < 0) return this
        val clip = clips[i]
        val at = sourceTimeAt(i, positionMs)
        if (!canCut(clip, at)) return this
        val parts = listOf(clip.part(clip.startMs, at), clip.part(at, clip.endMs).copy(id = nextId, transition = "none"))
        return copy(clips = clips.take(i) + parts + clips.drop(i + 1), nextId = nextId + 1)
    }

    /** Drops what is before the playhead in the clip under it. */
    fun trimStart(positionMs: Long): Timeline = trim(positionMs) { c, at -> c.part(at, c.endMs) }

    /** Drops what is after the playhead in the clip under it. */
    fun trimEnd(positionMs: Long): Timeline = trim(positionMs) { c, at -> c.part(c.startMs, at) }

    private fun trim(positionMs: Long, change: (Clip, Long) -> Clip): Timeline {
        val i = indexAt(positionMs)
        if (i < 0) return this
        val at = sourceTimeAt(i, positionMs)
        if (!canCut(clips[i], at)) return this
        return copy(clips = clips.mapIndexed { n, c -> if (n == i) change(c, at) else c })
    }

    fun delete(id: Long): Timeline = copy(clips = clips.filterNot { it.id == id })

    fun duplicate(id: Long): Timeline {
        val i = clips.indexOfFirst { it.id == id }
        if (i < 0) return this
        val list = clips.toMutableList().apply { add(i + 1, clips[i].copy(id = nextId)) }
        return copy(clips = list, nextId = nextId + 1)
    }

    fun move(id: Long, by: Int): Timeline {
        val i = clips.indexOfFirst { it.id == id }
        val j = i + by
        if (i < 0 || j !in clips.indices) return this
        return copy(clips = clips.toMutableList().apply { add(j, removeAt(i)) })
    }

    fun moveTo(id: Long, index: Int): Timeline {
        val i = clips.indexOfFirst { it.id == id }
        return if (i < 0) this else move(id, index.coerceIn(0, clips.lastIndex) - i)
    }

    /** Moves the ends of a clip by source milliseconds, outwards too while the source lasts. */
    fun drag(id: Long, startBy: Long, endBy: Long): Timeline = update(id) {
        val from = (it.startMs + startBy).coerceIn(0, it.endMs - MIN_MS)
        val to = (it.endMs + endBy).coerceIn(from + MIN_MS, it.sourceDurationMs)
        it.part(from, to)
    }

    fun update(id: Long, change: (Clip) -> Clip): Timeline =
        copy(clips = clips.map { if (it.id == id) change(it) else it })

    /** Adds a beat at [positionMs], or removes the one already there. */
    fun toggleBeat(positionMs: Long): Timeline {
        val near = beats.filter { kotlin.math.abs(it - positionMs) < 100 }
        return copy(beats = if (near.isEmpty()) (beats + positionMs).sorted() else beats - near.toSet())
    }

    companion object { const val MIN_MS = 100L }
}

/**
 * Cuts videos to the beats of a song: one piece per beat, taking the videos in turn and carrying on
 * through each one. [sources] are (uri, length). Stops when no video has enough left.
 */
fun beatCut(sources: List<Pair<String, Long>>, beats: List<Long>, songMs: Long, music: String): Timeline {
    val cuts = mutableListOf(0L)
    (beats + songMs).forEach { if (it <= songMs && it - cuts.last() >= Timeline.MIN_MS) cuts += it }
    val used = LongArray(sources.size)
    val clips = mutableListOf<Clip>()
    var turn = 0
    for ((from, to) in cuts.zipWithNext()) {
        val length = to - from
        val pick = sources.indices.map { (turn + it) % sources.size }
            .firstOrNull { sources[it].second - used[it] >= length } ?: break
        val (uri, total) = sources[pick]
        // Muted, so the song is what is heard.
        clips += Clip(clips.size + 1L, uri, total, used[pick], used[pick] + length, muted = true)
        used[pick] += length
        turn = pick + 1
    }
    val end = clips.sumOf { it.durationMs }
    return Timeline(clips, clips.size + 1L, music = music, beats = beats.filter { it < end })
}

/**
 * A template's cuts and looks with other videos in them: each clip takes the next video in turn and
 * carries on where that video was last used. [sources] are (uri, length).
 */
fun fillTemplate(template: Timeline, sources: List<Pair<String, Long>>): Timeline {
    if (sources.isEmpty()) return template.copy(clips = emptyList())
    val used = LongArray(sources.size)
    val clips = template.clips.mapIndexed { i, clip ->
        val pick = i % sources.size
        val (uri, total) = sources[pick]
        val length = minOf(clip.endMs - clip.startMs, total)
        val from = if (used[pick] + length <= total) used[pick] else 0L
        used[pick] = from + length
        clip.copy(uri = uri, sourceDurationMs = total, startMs = from, endMs = from + length)
    }
    return template.copy(clips = clips)
}

/** Key to label, in the order offered. */
val EFFECT_NAMES = listOf(
    "none" to "None", "shake" to "Shake", "pulse" to "Pulse", "swing" to "Swing", "spin" to "Spin in",
    "flash" to "Flash", "strobe" to "Strobe",
    "zoomin" to "Zoom in", "zoomout" to "Zoom out", "left" to "From left", "right" to "From right",
    "up" to "From top", "down" to "From below", "bounce" to "Bounce", "wobble" to "Wobble",
    "heartbeat" to "Heartbeat", "jitter" to "Jitter", "drift" to "Drift", "rock" to "Rock", "bloom" to "Bloom",
)

/**
 * Where an effect puts the picture: shift as shares of its width and height (right and down),
 * size, clockwise turn in degrees, and how far it is washed towards white.
 */
data class Motion(
    val dx: Float = 0f,
    val dy: Float = 0f,
    val scale: Float = 1f,
    val turn: Float = 0f,
    val white: Float = 0f,
)

fun motionAt(effect: String, localMs: Long): Motion {
    val s = localMs / 1000f
    fun wave(perSecond: Float) = kotlin.math.sin(2 * Math.PI.toFloat() * perSecond * s)
    return when (effect) {
        // Slightly larger, so the edges never show.
        "shake" -> Motion(dx = 0.03f * wave(9f), dy = 0.02f * wave(13f), scale = 1.08f)
        "pulse" -> Motion(scale = 1f + 0.08f * kotlin.math.abs(wave(1f)))
        "swing" -> Motion(turn = 5f * wave(0.8f), scale = 1.18f)
        "spin" -> (localMs / 600f).coerceIn(0f, 1f).let { Motion(turn = -360f * (1f - it), scale = 0.2f + 0.8f * it) }
        "flash" -> Motion(white = (1f - localMs / 400f).coerceIn(0f, 1f))
        "strobe" -> Motion(white = if (localMs % 250 < 80) 0.85f else 0f)
        "zoomin" -> Motion(scale = 1f + 0.8f * left(localMs))
        "zoomout" -> Motion(scale = 1f - 0.7f * left(localMs))
        "left" -> Motion(dx = -left(localMs))
        "right" -> Motion(dx = left(localMs))
        "up" -> Motion(dy = -left(localMs))
        "down" -> Motion(dy = left(localMs))
        "bounce" -> Motion(dy = -0.08f * kotlin.math.abs(wave(1.5f)), scale = 1.18f)
        "wobble" -> Motion(turn = 3f * wave(6f), scale = 1.12f)
        "heartbeat" -> (localMs % 1000).let { Motion(scale = 1f + if (it < 120 || it in 240..359) 0.1f else 0f) }
        "jitter" -> (localMs / 66).let { Motion(0.012f * (it * 7 % 5 - 2), 0.012f * (it * 3 % 5 - 2), 1.08f) }
        "drift" -> Motion(dx = 0.05f * wave(0.2f), scale = 1.12f)
        "rock" -> Motion(turn = 10f * wave(0.4f), scale = 1.35f)
        "bloom" -> Motion(scale = 1f + 0.2f * left(localMs), white = left(localMs))
        else -> Motion()
    }
}

/** What remains of the opening 600 ms, from 1 down to 0, easing out. */
private fun left(localMs: Long): Float = (1f - localMs / 600f).coerceIn(0f, 1f).let { it * it }

/**
 * Moves the layers and sounds of [next] so each stays on the moment of video it sat on in [old].
 * Those whose moment was cut away are removed.
 */
fun followClips(old: Timeline, next: Timeline): Timeline {
    fun moved(at: Long): Long? {
        val i = old.indexAt(at)
        if (i < 0) return at
        val clip = old.clips[i]
        val source = clip.sourceAt(at - old.startOf(i))
        fun holds(c: Clip) = c.uri == clip.uri && source >= c.startMs && source <= c.endMs
        val j = next.clips.indexOfFirst { it.id == clip.id && holds(it) }
            .takeIf { it >= 0 } ?: next.clips.indexOfFirst(::holds)
        return if (j < 0) null else next.startOf(j) + next.clips[j].localAt(source)
    }
    return next.copy(
        layers = next.layers.mapNotNull { l -> moved(l.startMs)?.let { l.copy(startMs = it) } },
        sounds = next.sounds.mapNotNull { s -> moved(s.startMs)?.let { s.copy(startMs = it) } },
        titles = next.titles.mapNotNull { t -> moved(t.startMs)?.let { t.copy(startMs = it) } },
        adjustments = next.adjustments.mapNotNull { a -> moved(a.startMs)?.let { a.copy(startMs = it) } },
    )
}

/** Key to label, in the order offered. */
val BACKGROUNDS = listOf(
    "black" to "Black", "white" to "White", "grey" to "Grey", "red" to "Red", "green" to "Green",
    "blue" to "Blue", "blur" to "Blurred",
)

fun backgroundColour(key: String): Int = when (key) {
    "white" -> 0xFFFFFFFF
    "grey" -> 0xFF808080
    "red" -> 0xFFD32F2F
    "green" -> 0xFF2E7D32
    "blue" -> 0xFF1565C0
    else -> 0xFF000000
}.toInt()

const val FADE_MS = 500L

const val TRANSITION_MS = 500L

/** Key to label, in the order offered. */
val TRANSITIONS = listOf(
    "none" to "None", "dissolve" to "Dissolve", "black" to "Fade black", "white" to "Fade white",
    "slide" to "Slide", "wipe" to "Wipe", "zoom" to "Zoom",
    "slideright" to "Slide right", "slideup" to "Slide up", "slidedown" to "Slide down",
    "wiperight" to "Wipe right", "wipeup" to "Wipe up", "wipedown" to "Wipe down", "circle" to "Circle",
    "blinds" to "Blinds", "checker" to "Checks", "clock" to "Clock", "spin" to "Spin", "shrink" to "Shrink",
    "squeeze" to "Squeeze", "split" to "Split open",
)

private val DIPS = setOf("black", "white")

/**
 * One moment of a transition. [progress] runs from 0, where the old picture or the colour hides
 * everything, to 1, where only the clip shows. [from] is the clip whose last frame is drawn.
 */
data class Transition(val kind: String, val progress: Float, val from: Int) {
    val opacity: Float get() = if (kind in listOf("dissolve", "black", "white", "zoom", "spin", "shrink")) 1f - progress else 1f
}

/** Finds sudden jumps in loudness. [levels] holds one peak per [windowMs]. */
fun findBeats(levels: List<Int>, windowMs: Long): List<Long> {
    val beats = mutableListOf<Long>()
    val span = (1000 / windowMs).toInt()
    levels.forEachIndexed { i, level ->
        val before = levels.subList((i - span).coerceAtLeast(0), i)
        val usual = if (before.isEmpty()) 0.0 else before.average()
        val rising = i == 0 || level > levels[i - 1] * 1.3
        val at = i * windowMs
        if (level > 2000 && level > usual * 1.5 && rising && (beats.isEmpty() || at - beats.last() >= 250)) {
            beats += at
        }
    }
    return beats
}

fun fadeDarkness(localMs: Long, durationMs: Long): Float {
    val edge = minOf(localMs, durationMs - localMs)
    return (1f - edge.toFloat() / FADE_MS).coerceIn(0f, 1f)
}

/** Output width and height (always even) for a source size, canvas ratio and short side. */
fun outputSize(width: Int, height: Int, ratio: String, resolution: Int): Pair<Int, Int> {
    val aspect = aspectOf(ratio) ?: (width.toFloat() / height)
    val short = if (resolution > 0) resolution else minOf(width, height)
    val w = if (aspect >= 1f) short * aspect else short.toFloat()
    val h = if (aspect >= 1f) short.toFloat() else short / aspect
    return (w.toInt() / 2 * 2) to (h.toInt() / 2 * 2)
}

const val ZOOM_TO = 1.3f

/** Picture scale of a zooming clip [localMs] after its start. */
fun zoomAt(localMs: Long, durationMs: Long): Float =
    1f + (ZOOM_TO - 1f) * (localMs.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)

fun aspectOf(ratio: String): Float? = when (ratio) {
    "9:16" -> 9f / 16f
    "4:5" -> 4f / 5f
    "3:4" -> 3f / 4f
    "4:3" -> 4f / 3f
    "21:9" -> 21f / 9f
    "1:1" -> 1f
    "16:9" -> 16f / 9f
    else -> null
}

data class History(
    val present: Timeline = Timeline(),
    val past: List<Timeline> = emptyList(),
    val future: List<Timeline> = emptyList(),
) {
    fun apply(next: Timeline) =
        if (next == present) this else History(next, past + present, emptyList())

    fun undo() = if (past.isEmpty()) this
    else History(past.last(), past.dropLast(1), listOf(present) + future)

    fun redo() = if (future.isEmpty()) this
    else History(future.first(), past + present, future.drop(1))
}

/** The level at [ms] between volume points; the first and last hold outside them. 1 with no points. */
fun pointLevel(points: List<Pair<Long, Float>>, ms: Long): Float {
    if (points.isEmpty()) return 1f
    val next = points.indexOfFirst { it.first > ms }
    if (next == 0) return points.first().second
    if (next < 0) return points.last().second
    val (a, from) = points[next - 1]
    val (b, to) = points[next]
    return from + (to - from) * (ms - a) / (b - a)
}
