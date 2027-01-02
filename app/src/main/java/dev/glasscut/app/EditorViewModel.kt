package dev.glasscut.app

import android.provider.OpenableColumns
import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import java.io.File
import kotlin.concurrent.thread

private const val PHOTO_MS = 3000L
private const val FREEZE_MS = 1500L

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    var history by mutableStateOf(History()); private set
    var selectedId by mutableStateOf<Long?>(null); private set
    var playheadMs by mutableLongStateOf(0L)
    var exporting by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var lastExport: Uri? = null; private set

    val timeline get() = history.present
    val selected get() = timeline.clips.firstOrNull { it.id == selectedId }

    var busy by mutableStateOf(false); private set

    /** Adds videos straight away; photos are first turned into 3 second clips. */
    fun import(uris: List<Uri>, done: () -> Unit = {}) {
        val app = getApplication<Application>()
        uris.forEach { keepAccess(it) }
        val queue = ArrayDeque(uris)
        var failed = 0
        busy = true
        fun addNext() {
            val uri = queue.removeFirstOrNull()
            if (uri == null) {
                busy = false
                message = if (failed > 0) "Could not read $failed file(s)" else null
                done()
                return
            }
            fun add(video: Uri) {
                val duration = durationOf(video)
                if (duration > 0) change(timeline.add(video.toString(), duration)) else failed++
                addNext()
            }
            val isPhoto = app.contentResolver.getType(uri)?.startsWith("image/")
                ?: uri.toString().endsWith(".png")
            if (isPhoto) stillToVideo(app, uri, PHOTO_MS) { result ->
                val video = result.getOrNull()
                if (video != null) add(video) else { failed++; addNext() }
            } else add(uri)
        }
        addNext()
    }

    private fun keepAccess(uri: Uri) {
        runCatching {
            getApplication<Application>().contentResolver
                .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Holds the frame under the playhead for a moment, right after the selected clip's split point. */
    fun freeze() {
        val i = timeline.indexAt(playheadMs)
        if (i < 0 || busy) return
        val clip = timeline.clips[i]
        val app = getApplication<Application>()
        val sourceMs = clip.sourceAt(playheadMs - timeline.startOf(i))
        val r = MediaMetadataRetriever()
        val frame = try {
            r.setDataSource(app, Uri.parse(clip.uri))
            r.getFrameAtTime(sourceMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
        } finally {
            r.release()
        } ?: return
        val picture = File(app.filesDir, "frame_${System.nanoTime()}.png")
        picture.outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
        busy = true
        val at = playheadMs
        stillToVideo(app, Uri.fromFile(picture), FREEZE_MS) { result ->
            busy = false
            val video = result.getOrNull()
            if (video == null) message = "Freeze failed" else {
                val cut = timeline.split(at)
                val target = cut.clips[cut.indexAt((at - 1).coerceAtLeast(0))]
                change(cut.insertAfter(target.id, video.toString(), durationOf(video)))
            }
        }
    }

    /** Swaps the selected clip for a copy that plays backwards; undo brings the original back. */
    fun reverse() {
        val clip = selected ?: return
        if (busy) return
        busy = true
        reverseClip(getApplication(), clip) { result ->
            busy = false
            val video = result.getOrNull()
            if (video == null) message = "Reverse failed" else {
                val length = durationOf(video)
                change(timeline.update(clip.id) {
                    it.copy(
                        uri = video.toString(), sourceDurationMs = length, startMs = 0, endMs = length,
                        curve = it.curve.reversed(),
                    )
                })
            }
        }
    }

    /** Starts a new project with [videos] cut to the beats of [music]. */
    fun beatsClips(videos: List<Uri>, music: Uri) {
        if (busy || videos.isEmpty()) return
        busy = true
        message = null
        (videos + music).forEach(::keepAccess)
        val app = getApplication<Application>()
        background({
            val beats = findBeats(soundLevels(app, music.toString(), 20), 20)
            require(beats.isNotEmpty()) { "No beats" }
            val sources = videos.map { it.toString() to durationOf(it) }
            beatCut(sources, beats, durationOf(music), music.toString()).also { require(it.clips.isNotEmpty()) }
        }) { result ->
            val built = result.getOrNull()
            if (built == null) message = "Could not cut to that song: no clear beat, or the videos are too short"
            else {
                val id = "project_${System.currentTimeMillis()}"
                Drafts.save(app, id, built)
                openDraft(Draft(id, System.currentTimeMillis(), built))
            }
        }
    }

    /** Saves the picture at [atMs] of a video as it is. */
    fun captureFrame(video: Uri, atMs: Long) {
        if (busy) return
        busy = true
        val app = getApplication<Application>()
        background({
            val r = MediaMetadataRetriever()
            val frame = try {
                r.setDataSource(app, video)
                requireNotNull(r.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
            } finally {
                r.release()
            }
            savePicture(app, frame)
        }) { result ->
            lastCover = result.getOrNull()
            message = if (result.isSuccess) "Frame saved to Pictures/GlassCut" else "Could not save the frame"
        }
    }

    fun clearMessage() { message = null }

    fun setMusic(uri: Uri?) {
        uri?.let { keepAccess(it) }
        change(timeline.copy(music = uri?.toString()))
    }

    fun edit(change: (Clip) -> Clip) {
        selectedId?.let { id -> change(timeline.update(id, change)) }
    }

    fun setRatio(ratio: String) = change(timeline.copy(ratio = ratio))
    fun setResolution(resolution: Int) = change(timeline.copy(resolution = resolution))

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

    private var draftId: String? = null
    var drafts by mutableStateOf(Drafts.list(app)); private set

    private fun change(next: Timeline) {
        val old = timeline
        // Only when the video itself was cut or moved: placing a layer must stay where it was put.
        val follows = next.mainTrack && next.clips != old.clips && next.layers == old.layers && next.sounds == old.sounds
        history = history.apply(if (follows) followClips(old, next) else next)
        settle()
        save()
    }

    private fun save() {
        if (history.past.isEmpty() && history.future.isEmpty()) return
        val id = draftId ?: "project_${System.currentTimeMillis()}".also { draftId = it }
        Drafts.save(getApplication(), id, timeline)
    }

    fun openDraft(draft: Draft) {
        draftId = draft.id
        history = History(draft.timeline)
        selectedId = null
        playheadMs = 0
        message = null
        settle()
    }

    fun deleteDraft(id: String) {
        Drafts.delete(getApplication(), id)
        drafts = Drafts.list(getApplication())
    }

    /** Back to the project list; the draft is already on disk. */
    fun close() {
        if (busy || exporting) return
        stopRecording()
        draftId = null
        history = History()
        selectedId = null
        playheadMs = 0
        message = null
        lastExport = null
        drafts = Drafts.list(getApplication())
    }

    fun extractSound() {
        val clip = selected ?: return
        if (busy) return
        busy = true
        extractAudio(getApplication(), clip) { result ->
            busy = false
            val sound = result.getOrNull()
            if (sound == null) message = "This clip has no sound to extract" else {
                change(timeline.update(clip.id) { it.copy(muted = true) }.copy(music = sound.toString()))
            }
        }
    }

    var lastCover: Uri? = null; private set

    var templates by mutableStateOf(Drafts.templates(app)); private set

    fun saveTemplate() {
        if (timeline.clips.isEmpty()) return
        Drafts.saveTemplate(getApplication(), timeline)
        templates = Drafts.templates(getApplication())
        message = "Template saved. It is on the home page."
    }

    fun deleteTemplate(id: String) {
        Drafts.deleteTemplate(getApplication(), id)
        templates = Drafts.templates(getApplication())
    }

    /** Starts a new project shaped like [template], filled with [videos]. */
    fun useTemplate(template: Timeline, videos: List<Uri>) {
        videos.forEach(::keepAccess)
        val sources = videos.map { it.toString() to durationOf(it) }.filter { it.second > 0 }
        if (sources.isEmpty()) {
            message = "Could not read those videos"
            return
        }
        val id = "project_${System.currentTimeMillis()}"
        val built = fillTemplate(template, sources)
        Drafts.save(getApplication(), id, built)
        openDraft(Draft(id, System.currentTimeMillis(), built))
    }

    fun savePhoto(make: () -> Bitmap) {
        if (busy) return
        busy = true
        val app = getApplication<Application>()
        background({ savePicture(app, make()) }) { result ->
            lastCover = result.getOrNull()
            message = if (result.isSuccess) "Photo saved to Pictures/GlassCut" else "Could not save the photo"
        }
    }

    /** Home page Overlay: the first file is the video, the rest go on top of it. */
    fun overlay(uris: List<Uri>) {
        if (uris.isEmpty() || busy) return
        import(uris.take(1)) {
            playheadMs = 0
            uris.drop(1).forEach(::addLayerFile)
        }
    }

    fun setBackground(key: String) = change(timeline.copy(background = key))

    /** Imported colour tables, fonts and stickers, newest last. */
    var luts by mutableStateOf(listAssets("luts"))
        private set
    var fonts by mutableStateOf(listAssets("fonts"))
        private set
    var stickers by mutableStateOf(listAssets("stickers"))
        private set

    private fun listAssets(kind: String): List<File> =
        File(getApplication<Application>().filesDir, kind).listFiles()?.sortedBy { it.lastModified() }.orEmpty()

    private fun nameOf(uri: Uri): String {
        val shown = runCatching {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return shown ?: uri.lastPathSegment.orEmpty()
    }

    /** Adds a font, sticker, LUT or a zip of them; returns the new files. */
    fun importAsset(uri: Uri): List<File> {
        val app = getApplication<Application>()
        val added = runCatching {
            app.contentResolver.openInputStream(uri)!!.use { addAssets(app.filesDir, nameOf(uri), it) }
        }.getOrDefault(emptyList())
        luts = listAssets("luts")
        fonts = listAssets("fonts")
        stickers = listAssets("stickers")
        message = if (added.isEmpty()) "No fonts, stickers or LUTs found in that file" else "Added ${added.size}"
        return added
    }

    fun importLut(uri: Uri) {
        val file = importAsset(uri).firstOrNull { it.parentFile?.name == "luts" } ?: return
        edit { it.copy(lut = Uri.fromFile(file).toString()) }
    }

    fun setPictureBackground(uri: Uri) {
        val app = getApplication<Application>()
        val file = File(app.filesDir, "background_${System.currentTimeMillis()}")
        val copied = runCatching {
            app.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        }.isSuccess
        if (copied) setBackground("picture:" + Uri.fromFile(file)) else message = "Could not read that picture"
    }

    fun toggleMainTrack() = change(timeline.copy(mainTrack = !timeline.mainTrack))

    var soundId by mutableStateOf<Long?>(null)

    private fun newSound(uri: String, name: String, startMs: Long, lengthMs: Long) {
        if (timeline.clips.isEmpty()) return
        val id = timeline.nextId
        change(timeline.addSound(uri, name, startMs.coerceIn(0, timeline.durationMs), lengthMs))
        soundId = id
    }

    fun addEffect(key: String) {
        val name = EFFECTS.first { it.first == key }.second
        newSound(Uri.fromFile(effectFile(getApplication(), key)).toString(), name, playheadMs, effectMs(key))
    }

    val sound get() = timeline.sounds.firstOrNull { it.id == soundId }

    fun editSound(change: (Sound) -> Sound) {
        soundId?.let { id -> change(timeline.copy(sounds = timeline.sounds.map { if (it.id == id) change(it) else it })) }
    }

    /** Puts an audio file on its own track at the playhead, to be moved, trimmed and levelled. */
    fun addSoundFile(uri: Uri) {
        keepAccess(uri)
        val length = durationOf(uri)
        if (length > 0) newSound(uri.toString(), "Audio", playheadMs, length) else message = "Could not read that audio"
    }

    var titleId by mutableStateOf<Long?>(null)
    val title get() = timeline.titles.firstOrNull { it.id == titleId }

    fun addTitle(text: String) {
        if (text.isBlank() || timeline.clips.isEmpty()) return
        val id = timeline.nextId
        val start = playheadMs.coerceAtMost((timeline.durationMs - 500).coerceAtLeast(0))
        val length = minOf(2000L, timeline.durationMs - start)
        change(timeline.copy(titles = timeline.titles + Title(id, text, start, length), nextId = id + 1))
        titleId = id
    }

    fun editTitle(change: (Title) -> Title) {
        titleId?.let { id -> change(timeline.copy(titles = timeline.titles.map { if (it.id == id) change(it) else it })) }
    }

    fun removeTitle() {
        titleId?.let { id -> change(timeline.copy(titles = timeline.titles.filterNot { it.id == id })) }
        titleId = null
    }

    /** Milliseconds from the start of the selected clip to the playhead. */
    private fun intoClip(clip: Clip): Long =
        (playheadMs - timeline.startOf(timeline.clips.indexOf(clip))).coerceIn(0, clip.durationMs)

    /** Records a zoom and position at the playhead, replacing a key already within 100 ms. */
    fun setKey(change: (ClipKey) -> ClipKey) {
        val clip = selected ?: return
        val at = intoClip(clip)
        val key = change(clip.keyAt(at)).copy(atMs = at)
        edit { c -> c.copy(keys = (c.keys.filter { kotlin.math.abs(it.atMs - at) >= 100 } + key).sortedBy { it.atMs }) }
    }

    fun clearKeys() = edit { it.copy(keys = emptyList()) }

    fun addHit(kind: String, strength: Float, lengthMs: Long) {
        val clip = selected ?: return
        val hit = Hit(kind, intoClip(clip), lengthMs, strength)
        edit { it.copy(hits = it.hits + hit) }
    }

    fun clearHits() = edit { it.copy(hits = emptyList()) }

    fun setTransitionLength(ms: Long) {
        cutId?.let { id -> change(timeline.update(id) { it.copy(transitionMs = ms) }) }
    }

    /** Saves a small file with the edit and what changed since it was opened, without the videos. */
    fun sendBack() {
        val id = draftId
        if (timeline.clips.isEmpty() || busy) return
        if (Build.VERSION.SDK_INT < 29) {
            message = "Project files need Android 10 or newer"
            return
        }
        busy = true
        val app = getApplication<Application>()
        val current = timeline
        background({
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "GlassCut_changes_${System.currentTimeMillis()}.zip")
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            }
            val uri = requireNotNull(app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
            app.contentResolver.openOutputStream(uri).use { Drafts.sendBack(app, id, current, requireNotNull(it)) }
            uri
        }) { result ->
            lastPackage = result.getOrNull()
            message = if (result.isSuccess) "Changes saved to Downloads" else "Could not save the changes"
        }
    }

    fun editMusic(edit: (Timeline) -> Timeline) = change(edit(timeline))

    fun splitSound() {
        soundId?.let { change(timeline.splitSound(it, playheadMs)) }
    }

    /** Sets the selected sound's volume from the playhead on, as a volume keyframe. */
    fun soundPoint(level: Float) = editSound { s ->
        val at = (playheadMs - s.startMs).coerceIn(0, s.durationMs)
        s.copy(points = (s.points.filter { it.first != at } + (at to level)).sortedBy { it.first })
    }

    /** The same for the selected clip's own sound. */
    fun clipPoint(level: Float) {
        val i = timeline.clips.indexOfFirst { it.id == selectedId }
        if (i < 0) return
        val at = (playheadMs - timeline.startOf(i)).coerceIn(0, timeline.clips[i].durationMs)
        edit { c -> c.copy(volumePoints = (c.volumePoints.filter { it.first != at } + (at to level)).sortedBy { it.first }) }
    }

    /** Moves a sound, text, overlay or adjustment, sticking to nearby beats and edges. */
    fun moveItem(id: Long, toMs: Long, lengthMs: Long) {
        val start = snapMove(toMs, lengthMs, timeline.snapPoints(playheadMs, id))
        change(timeline.retime(id, start.coerceIn(0, timeline.durationMs), lengthMs))
    }

    /** Trims one, with the edge being pulled sticking the same way. */
    fun trimItem(id: Long, startMs: Long, lengthMs: Long, oldStartMs: Long) {
        val points = timeline.snapPoints(playheadMs, id)
        val start = if (startMs != oldStartMs) snap(startMs, points) else startMs
        val end = if (startMs != oldStartMs) startMs + lengthMs else snap(startMs + lengthMs, points)
        change(timeline.retime(id, start, end - start))
    }

    var adjustmentId by mutableStateOf<Long?>(null)
    val adjustment get() = timeline.adjustments.firstOrNull { it.id == adjustmentId }

    fun addAdjustment() {
        if (timeline.clips.isEmpty()) return
        val id = timeline.nextId
        val start = playheadMs.coerceAtMost((timeline.durationMs - 500).coerceAtLeast(0))
        change(timeline.addAdjustment(start, minOf(3000L, timeline.durationMs - start)))
        adjustmentId = id
    }

    fun removeAdjustment() {
        change(timeline.copy(adjustments = timeline.adjustments.filterNot { it.id == adjustmentId }))
        adjustmentId = null
    }

    private fun editAdjustment(change: (Adjustment) -> Adjustment) = change(
        timeline.copy(adjustments = timeline.adjustments.map { if (it.id == adjustmentId) change(it) else it }),
    )

    /** Changes the look of the chosen adjustment layer, or else of the selected clip. */
    fun editLook(change: (Look) -> Look) {
        if (adjustment != null) editAdjustment { it.copy(look = change(it.look)) } else edit { it.copy(look = change(it.look)) }
    }

    var presets by mutableStateOf(Presets.all(app)); private set

    fun savePreset(name: String) {
        val look = adjustment?.look ?: selected?.look ?: return
        if (name.isBlank()) return
        Presets.save(getApplication(), name.trim(), look)
        presets = Presets.all(getApplication())
    }

    /** Milliseconds into whatever the mask belongs to. */
    fun maskTime(): Long {
        adjustment?.let { return (playheadMs - it.startMs).coerceIn(0, it.durationMs) }
        return selected?.let { intoClip(it) } ?: 0
    }

    private fun setMask(make: (Mask?) -> Mask?) {
        if (adjustment != null) editAdjustment { it.copy(mask = make(it.mask)) } else edit { it.copy(mask = make(it.mask)) }
    }

    fun drawMask(points: List<Pair<Float, Float>>) = setMask { (it ?: Mask()).copy(points = points, keys = emptyList()) }
    fun editMask(change: (Mask) -> Mask) = setMask { it?.let(change) }
    fun removeMask() = setMask { null }

    var library by mutableStateOf(Library.list(app)); private set

    fun addToLibrary(uri: Uri) {
        val app = getApplication<Application>()
        val added = runCatching { Library.add(app, nameOf(uri), app.contentResolver.openInputStream(uri)!!) }
        library = Library.list(app)
        message = if (added.isSuccess) "Added to your sounds" else "Could not read that sound"
    }

    fun keepSound() {
        val s = sound ?: return
        val uri = Uri.parse(s.uri)
        val ending = uri.lastPathSegment.orEmpty().substringAfterLast('.', "m4a")
        val app = getApplication<Application>()
        val added = runCatching { Library.add(app, "${s.name} ${s.id}.$ending", app.contentResolver.openInputStream(uri)!!) }
        library = Library.list(app)
        message = if (added.isSuccess) "Added to your sounds" else "Could not keep that sound"
    }

    fun removeSound() {
        soundId?.let { change(timeline.removeSound(it)) }
        soundId = null
    }

    var recording by mutableStateOf(false); private set
    private var recorder: MediaRecorder? = null
    private var voiceFile: File? = null
    private var voiceStart = 0L

    /** Records the microphone; the result starts where the playhead is now. */
    fun startRecording() {
        if (recording || timeline.clips.isEmpty()) return
        val app = getApplication<Application>()
        val file = File(app.filesDir, "voice_${System.nanoTime()}.m4a")
        val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else @Suppress("DEPRECATION") MediaRecorder()
        val started = runCatching {
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioSamplingRate(44_100)
            next.setAudioEncodingBitRate(128_000)
            next.setOutputFile(file.absolutePath)
            next.prepare()
            next.start()
        }
        if (started.isFailure) {
            next.release()
            message = "Could not use the microphone"
            return
        }
        recorder = next
        voiceFile = file
        voiceStart = playheadMs
        recording = true
    }

    fun stopRecording() {
        val current = recorder ?: return
        val file = voiceFile ?: return
        val stopped = runCatching { current.stop() }
        current.release()
        recorder = null
        recording = false
        val length = if (stopped.isSuccess) durationOf(Uri.fromFile(file)) else 0
        if (length > 0) newSound(Uri.fromFile(file).toString(), "Voice", voiceStart, length)
        else message = "Nothing was recorded"
    }

    fun microphoneRefused() { message = "GlassCut needs the microphone to record" }

    override fun onCleared() {
        recorder?.release()
        recorder = null
    }

    /** The clip whose incoming cut is being given a transition. */
    var cutId by mutableStateOf<Long?>(null)

    fun setTransition(kind: String) {
        cutId?.let { id -> change(timeline.update(id) { it.copy(transition = kind) }) }
    }

    var layerId by mutableStateOf<Long?>(null)
    val layer get() = timeline.layers.firstOrNull { it.id == layerId }

    private fun newLayer(uri: String, isVideo: Boolean, lengthMs: Long) {
        if (timeline.clips.isEmpty()) return
        val start = playheadMs.coerceAtMost((timeline.durationMs - 500).coerceAtLeast(0))
        val id = timeline.nextId
        change(timeline.addLayer(uri, isVideo, start, lengthMs))
        layerId = id
    }

    fun addLayerFile(uri: Uri) {
        keepAccess(uri)
        val type = getApplication<Application>().contentResolver.getType(uri)
            ?: if (uri.toString().endsWith(".mp4")) "video/mp4" else "image/png"
        if (type.startsWith("video/")) {
            val length = durationOf(uri)
            if (length > 0) newLayer(uri.toString(), true, length) else message = "Could not read that video"
        } else newLayer(uri.toString(), false, 3000)
    }

    fun addSticker(emoji: String) = newLayer("sticker:$emoji", false, 3000)

    fun editLayer(change: (Layer) -> Layer) {
        layerId?.let { id -> change(timeline.updateLayer(id, change)) }
    }

    fun removeLayer() {
        layerId?.let { change(timeline.removeLayer(it)) }
        layerId = null
    }
    var lastPackage: Uri? = null; private set

    fun moveTo(id: Long, index: Int) = change(timeline.moveTo(id, index))
    fun drag(id: Long, startBy: Long, endBy: Long) {
        var end = endBy
        val i = timeline.clips.indexOfFirst { it.id == id }
        // A clip's right edge sticks to beats and to other items' edges.
        if (i >= 0 && endBy != 0L) {
            val clip = timeline.clips[i]
            val old = timeline.startOf(i) + clip.durationMs
            val wanted = old + (endBy / clip.speed).toLong()
            val stops = timeline.beats + timeline.sounds.flatMap { listOf(it.startMs, it.startMs + it.durationMs) }
            val stuck = snap(wanted, stops)
            if (stuck != wanted) end = ((stuck - old) * clip.speed).toLong()
        }
        change(timeline.drag(id, startBy, end))
    }

    fun cover() {
        if (timeline.clips.isEmpty() || busy || exporting) return
        busy = true
        saveCover(getApplication(), timeline, playheadMs) { result ->
            busy = false
            lastCover = result.getOrNull()
            message = if (result.isSuccess) "Cover saved to Pictures/GlassCut" else "Cover failed"
        }
    }

    /** Puts the project and its media in one file in Downloads, to carry to another phone. */
    fun packageProject(password: String = "", expiryDays: Int = 0) {
        if (timeline.clips.isEmpty() || busy) return
        if (Build.VERSION.SDK_INT < 29) {
            message = "Project files need Android 10 or newer"
            return
        }
        busy = true
        val app = getApplication<Application>()
        val current = timeline
        background({
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "GlassCut_${System.currentTimeMillis()}.zip")
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            }
            val uri = requireNotNull(app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
            val expires = if (expiryDays > 0) System.currentTimeMillis() + expiryDays * 86_400_000L else 0L
            app.contentResolver.openOutputStream(uri).use {
                Drafts.pack(app, current, requireNotNull(it), password, expires)
            }
            uri
        }) { result ->
            lastPackage = result.getOrNull()
            message = if (result.isSuccess) "Project saved to Downloads" else "Could not save the project"
        }
    }

    /** The project file waiting for its password, if any. */
    var locked by mutableStateOf<Uri?>(null)

    fun importProject(uri: Uri, password: String = "") {
        if (busy) return
        busy = true
        val app = getApplication<Application>()
        background({
            app.contentResolver.openInputStream(uri).use { Drafts.unpack(app, requireNotNull(it), password) }
        }) { result ->
            val draft = result.getOrNull()
            if (draft != null) {
                locked = null
                openDraft(draft)
            } else when (result.exceptionOrNull()) {
                is NeedsPassword -> {
                    locked = uri
                    message = if (password.isEmpty()) null else "Wrong password"
                }
                is Expired -> { locked = null; message = "This project file has expired" }
                else -> message = "Could not open that project"
            }
        }
    }

    private fun <T> background(work: () -> T, done: (Result<T>) -> Unit) {
        thread {
            val result = runCatching(work)
            Handler(Looper.getMainLooper()).post { busy = false; done(result) }
        }
    }

    fun setFps(fps: Int) = change(timeline.copy(fps = fps))
    fun setBitrate(mbps: Float) = change(timeline.copy(bitrateMbps = mbps))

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
    fun setSpeed(speed: Float) = onSelected { t, id -> t.update(id) { it.copy(speed = speed, curve = emptyList()) } }

    fun toggleBeat() = change(timeline.toggleBeat(playheadMs))

    /** Marks the beats of the music, as far as the video runs. */
    fun findMusicBeats() {
        val music = timeline.music
        if (music == null) {
            message = "Add music first"
            return
        }
        if (busy) return
        busy = true
        val app = getApplication<Application>()
        thread {
            val found = runCatching { findBeats(soundLevels(app, music, 20), 20) }
            Handler(Looper.getMainLooper()).post {
                busy = false
                val beats = found.getOrNull()
                if (beats == null) message = "Could not read the music" else {
                    change(timeline.copy(beats = beats.filter { it < timeline.durationMs }))
                }
            }
        }
    }
    fun toggleMute() = onSelected { t, id -> t.update(id) { it.copy(muted = !it.muted) } }
    /** The speaker before the timeline: silences every clip, or brings them all back. */
    fun muteAll() {
        val mute = !timeline.clips.all { it.muted }
        change(timeline.copy(clips = timeline.clips.map { it.copy(muted = mute) }))
    }
    fun undo() { history = history.undo(); settle(); save() }
    fun redo() { history = history.redo(); settle(); save() }

    fun exportVideo() {
        if (timeline.clips.isEmpty() || exporting || busy) return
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
