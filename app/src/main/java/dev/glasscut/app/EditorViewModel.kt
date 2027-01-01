package dev.glasscut.app

import android.app.Application
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    var history by mutableStateOf(History()); private set
    var selectedId by mutableStateOf<Long?>(null); private set
    var playheadMs by mutableLongStateOf(0L)
    var exporting by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var lastExport: Uri? = null; private set

    val timeline get() = history.present
    val selected get() = timeline.clips.firstOrNull { it.id == selectedId }

    fun import(uris: List<Uri>) {
        var next = timeline
        var failed = 0
        for (uri in uris) {
            runCatching {
                getApplication<Application>().contentResolver
                    .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val duration = durationOf(uri)
            if (duration > 0) next = next.add(uri.toString(), duration) else failed++
        }
        change(next)
        message = if (failed > 0) "Could not read $failed file(s)" else null
    }

    private fun durationOf(uri: Uri): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(getApplication<Application>(), uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0
        } catch (e: RuntimeException) {
            0
        } finally {
            r.release()
        }
    }

    private fun change(next: Timeline) {
        history = history.apply(next)
        settle()
    }

    /** Keeps the selection and playhead valid after any change. */
    private fun settle() {
        if (selected == null) selectedId = timeline.clips.getOrNull(timeline.indexAt(playheadMs))?.id
        playheadMs = playheadMs.coerceIn(0, timeline.durationMs)
    }

    fun select(id: Long) {
        selectedId = id
        val i = timeline.clips.indexOfFirst { it.id == id }
        val start = timeline.startOf(i)
        if (playheadMs < start || playheadMs >= start + timeline.clips[i].durationMs) playheadMs = start
    }

    private fun onSelected(edit: (Timeline, Long) -> Timeline) {
        selectedId?.let { change(edit(timeline, it)) }
    }

    fun split() = change(timeline.split(playheadMs))
    fun trimStart() {
        val start = timeline.startOf(timeline.indexAt(playheadMs).coerceAtLeast(0))
        val next = timeline.trimStart(playheadMs)
        if (next != timeline) playheadMs = start
        change(next)
    }
    fun trimEnd() = change(timeline.trimEnd(playheadMs))
    fun delete() = onSelected { t, id -> t.delete(id) }
    fun duplicate() = onSelected { t, id -> t.duplicate(id) }
    fun move(by: Int) = onSelected { t, id -> t.move(id, by) }
    fun setSpeed(speed: Float) = onSelected { t, id -> t.update(id) { it.copy(speed = speed) } }
    fun toggleMute() = onSelected { t, id -> t.update(id) { it.copy(muted = !it.muted) } }
    fun undo() { history = history.undo(); settle() }
    fun redo() { history = history.redo(); settle() }

    fun exportVideo() {
        if (timeline.clips.isEmpty() || exporting) return
        exporting = true
        message = null
        export(getApplication(), timeline) { result ->
            exporting = false
            lastExport = result.getOrNull()
            message = result.fold(
                { "Saved to Movies/GlassCut" },
                { "Export failed: ${it.message}" },
            )
        }
    }
}
