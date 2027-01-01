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
) {
    /** How long the clip lasts on the timeline, after speed. */
    val durationMs: Long get() = ((endMs - startMs) / speed).toLong()
}

/** Immutable edit model, so undo and redo are just a list of past timelines. */
data class Timeline(val clips: List<Clip> = emptyList(), private val nextId: Long = 1) {
    val durationMs: Long get() = clips.sumOf { it.durationMs }

    fun add(uri: String, sourceDurationMs: Long): Timeline =
        copy(clips = clips + Clip(nextId, uri, sourceDurationMs), nextId = nextId + 1)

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
        return clip.startMs + ((positionMs - startOf(index)) * clip.speed).toLong()
    }

    private fun canCut(clip: Clip, sourceMs: Long) =
        sourceMs - clip.startMs >= MIN_MS && clip.endMs - sourceMs >= MIN_MS

    fun split(positionMs: Long): Timeline {
        val i = indexAt(positionMs)
        if (i < 0) return this
        val clip = clips[i]
        val at = sourceTimeAt(i, positionMs)
        if (!canCut(clip, at)) return this
        val parts = listOf(clip.copy(endMs = at), clip.copy(id = nextId, startMs = at))
        return copy(clips = clips.take(i) + parts + clips.drop(i + 1), nextId = nextId + 1)
    }

    /** Drops what is before the playhead in the clip under it. */
    fun trimStart(positionMs: Long): Timeline = trim(positionMs) { c, at -> c.copy(startMs = at) }

    /** Drops what is after the playhead in the clip under it. */
    fun trimEnd(positionMs: Long): Timeline = trim(positionMs) { c, at -> c.copy(endMs = at) }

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

    fun update(id: Long, change: (Clip) -> Clip): Timeline =
        copy(clips = clips.map { if (it.id == id) change(it) else it })

    companion object { const val MIN_MS = 100L }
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
