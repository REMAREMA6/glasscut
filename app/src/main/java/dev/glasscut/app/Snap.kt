package dev.glasscut.app

const val SNAP_MS = 150L

/** The moments an edge being moved can stick to: beats, cuts, the playhead and other items' edges. */
fun Timeline.snapPoints(playheadMs: Long, except: Long): List<Long> = buildList {
    add(0L)
    add(playheadMs)
    addAll(beats)
    clips.indices.forEach { add(startOf(it)) }
    add(durationMs)
    fun edges(id: Long, start: Long, length: Long) {
        if (id != except) { add(start); add(start + length) }
    }
    sounds.forEach { edges(it.id, it.startMs, it.durationMs) }
    titles.forEach { edges(it.id, it.startMs, it.durationMs) }
    layers.forEach { edges(it.id, it.startMs, it.durationMs) }
    adjustments.forEach { edges(it.id, it.startMs, it.durationMs) }
}

/** [ms], or the nearest of [points] within reach. */
fun snap(ms: Long, points: List<Long>, reach: Long = SNAP_MS): Long =
    points.minByOrNull { kotlin.math.abs(it - ms) }?.takeIf { kotlin.math.abs(it - ms) <= reach } ?: ms

/** A move of [start]..[start]+[length] to [to], snapping whichever edge is nearer to something. */
fun snapMove(to: Long, length: Long, points: List<Long>, reach: Long = SNAP_MS): Long {
    val head = snap(to, points, reach)
    val tail = snap(to + length, points, reach) - length
    return when {
        head == to -> tail
        tail == to -> head
        kotlin.math.abs(head - to) <= kotlin.math.abs(tail - to) -> head
        else -> tail
    }.coerceAtLeast(0)
}

/** One item on the timeline that has its own start and length. [asked] is the row it wants, 0 for any. */
data class Span(val id: Long, val startMs: Long, val durationMs: Long, val asked: Int = 0)

/** A row for each item so that none on the same row overlap; a free asked-for row is honoured. */
fun lanes(items: List<Span>): Map<Long, Int> {
    val rows = mutableListOf<MutableList<Span>>()
    val out = LinkedHashMap<Long, Int>()
    fun free(row: Int, item: Span) = rows.getOrNull(row)
        ?.none { it.startMs < item.startMs + item.durationMs && item.startMs < it.startMs + it.durationMs } ?: true
    items.sortedWith(compareBy<Span> { if (it.asked > 0) 0 else 1 }.thenBy { it.startMs }).forEach { item ->
        var row = if (item.asked > 0) item.asked - 1 else 0
        while (!free(row, item)) row++
        while (rows.size <= row) rows.add(mutableListOf())
        rows[row].add(item)
        out[item.id] = row
    }
    return out
}
