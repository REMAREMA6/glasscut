package dev.glasscut.app

import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.anyIntent
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteOrder

/** Taps every button on a real emulator and checks the exported file, not just the screen. */
@RunWith(AndroidJUnit4::class)
class EditorTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val vm get() = ui.activity.editor
    private val shots by lazy { File(app.getExternalFilesDir(null), "shots").apply { mkdirs() } }

    private var watchdog: Thread? = null

    /** If a test is still going near its time limit, record what every thread is stuck on. */
    @Before fun watch() {
        watchdog = Thread {
            try {
                Thread.sleep(150_000)
            } catch (e: InterruptedException) {
                return@Thread
            }
            fun log(line: String) = android.util.Log.e("HANG", line)
            val queue = androidx.test.espresso.IdlingRegistry.getInstance().resources
            repeat(3) {
                queue.forEach { log("resource ${it.name} idle=${it.isIdleNow}") }
                androidx.compose.runtime.Recomposer.runningRecomposers.value.forEach {
                    log("recomposer pending=${it.hasPendingWork} changes=${it.changeCount}")
                }
                android.os.Looper.getMainLooper().dump(android.util.LogPrinter(android.util.Log.ERROR, "HANG"), "q ")
                log("clock ${ui.mainClock.currentTime}")
                fun views(view: android.view.View) {
                    if (view is androidx.compose.ui.platform.ViewRootForTest) {
                        log("root pendingMeasure=${view.hasPendingMeasureOrLayout} layoutRequested=${view.isLayoutRequested} dirty=${view.isDirty}")
                    }
                    if (view is android.view.ViewGroup) for (i in 0 until view.childCount) views(view.getChildAt(i))
                }
                views(ui.activity.window.decorView)
                Thread.sleep(3_000)
            }
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            File(shots, "hang-${System.currentTimeMillis()}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.apply { isDaemon = true; start() }
    }

    @After fun stopWatching() {
        watchdog?.interrupt()
    }

    @Before fun stubPicker() {
        // Two 3 second clips: pure red then pure blue, each with a tone.
        val uris = listOf("red.mp4", "blue.mp4").map { name ->
            val file = File(app.cacheDir, name)
            instrumentation.context.assets.open(name).use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            Uri.fromFile(file)
        }
        val data = Intent().apply {
            clipData = ClipData.newRawUri("v", uris[0]).apply { addItem(ClipData.Item(uris[1])) }
        }
        Intents.init()
        Intents.intending(anyIntent())
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, data))
    }

    @After fun release() = Intents.release()

    private fun shot(name: String) {
        ui.waitForIdle()
        Thread.sleep(900)
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        File(shots, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun exists(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** The tool that has to be opened before [tag] can be seen. */
    private fun parentOf(tag: String): String? = when {
        tag == "textFree" -> "text"
        tag.startsWith("trim") && tag != "trim" -> "trim"
        tag.startsWith("speed") && tag != "speed" || tag.startsWith("curve") || tag == "noCurve" -> "speed"
        tag.startsWith("pitch") -> "voice"
        tag == "mute" || tag.startsWith("volume") && tag != "volume" -> "volume"
        tag == "pictureFade" || tag == "soundFade" -> "fade"
        tag.startsWith("filter-") || tag in listOf("brightness", "contrast", "saturation") -> "filter"
        tag.startsWith("crop") && tag != "crop" -> "crop"
        tag in listOf("words", "setText", "textFadeIn") || tag.startsWith("textSize") ||
            tag.startsWith("place-") || tag.startsWith("color-") -> "text"
        tag.startsWith("ratio") -> "canvas"
        tag.startsWith("tr-") -> "cut1"
        tag == "exportGo" || tag.startsWith("size") || tag.startsWith("fps") || tag.startsWith("rate") -> "export"
        tag in listOf("package", "sendBack", "saveTemplate", "mainTrack", "filePassword") || tag.startsWith("expiry") -> "project"
        tag.startsWith("fx-") -> "fx"
        tag.startsWith("area") && tag != "area" -> "area"
        tag.startsWith("bg-") -> "canvas"
        tag.startsWith("lut-") -> "filter"
        tag == "denoise" -> "volume"
        tag.startsWith("font-") -> "text"
        tag.startsWith("blend-") -> "layers"
        tag in listOf("addMusic", "removeMusic", "beat", "autoBeats", "record", "removeSound", "splitSound") ||
            tag.startsWith("sfx-") -> "music"
        tag == "addLayer" || tag == "removeLayer" -> "layers"
        tag.startsWith("sticker-") || tag.startsWith("mask-") || tag.startsWith("chroma-") -> "layers"
        tag in listOf("keyframe", "startHere", "endHere", "asset-import") || tag.startsWith("mysticker-") -> "layers"
        else -> null
    }

    /** Opens whatever holds [tag]; anything outside a panel needs the panel closed first. */
    private fun reveal(tag: String) {
        val parent = parentOf(tag)
        if (tag == "done" || parent != null && exists(tag)) return
        if (exists("done")) { ui.onNodeWithTag("done").performClick(); ui.waitForIdle() }
        parent?.let { tap(it) }
    }

    /**
     * Scrolls to [node]. Panels that scroll up and down are swiped with a finger, as a person would:
     * the test library's own scroll never settles there.
     */
    private fun bring(tag: String, node: SemanticsNodeInteraction) {
        val inPanel = ui.onAllNodes(hasTestTag(tag) and hasAnyAncestor(hasTestTag("panelScroll")), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
        fun say(line: String) = android.util.Log.e("BRING", "$tag $line")
        say("inPanel=$inPanel")
        if (inPanel) {
            val panel = ui.onNodeWithTag("panelScroll", useUnmergedTree = true)
            for (attempt in 1..10) {
                val view = panel.fetchSemanticsNode().boundsInRoot
                val target = node.fetchSemanticsNode()
                val top = target.positionInRoot.y
                val below = top + target.size.height > view.bottom + 1
                val axis = panel.fetchSemanticsNode().config
                    .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)
                say("try $attempt top=$top height=${target.size.height} view=$view at=${axis?.value?.invoke()} max=${axis?.maxValue?.invoke()}")
                if (!below && top >= view.top - 1) break
                // Starts at the left edge, over the labels, so no slider is caught.
                panel.performTouchInput {
                    val from = Offset(24f, height * if (below) 0.8f else 0.2f)
                    swipe(from, Offset(24f, height * if (below) 0.35f else 0.65f), 600)
                }
                ui.waitForIdle()
            }
        }
        // Whatever is left is a row that scrolls sideways.
        say("scrollTo")
        runCatching { node.performScrollTo() }
    }

    private fun tap(tag: String) {
        reveal(tag)
        val node = ui.onNodeWithTag(tag)
        bring(tag, node)
        // Things on the timeline may have slid off the screen; press them where they are.
        if (tag.startsWith("clip") || tag.startsWith("cut") || tag.startsWith("sound") || tag.startsWith("layer") && tag != "layerX" ||
            tag in listOf("add", "music", "text", "layers", "cover", "muteAll")
        ) node.performSemanticsAction(SemanticsActions.OnClick) else node.performClick()
        ui.waitForIdle()
    }

    private fun scrub(ms: Long) {
        ui.onNodeWithTag("scrub").performSemanticsAction(SemanticsActions.SetProgress) { it(ms.toFloat()) }
        ui.waitForIdle()
    }

    private fun lengths() = vm.timeline.clips.map { it.durationMs }

    private fun near(expected: Long, actual: Long, slack: Long = 150) =
        assertTrue("expected about $expected, got $actual", kotlin.math.abs(expected - actual) <= slack)

    private fun import() {
        shot("01-home")
        tap("new")
        ui.waitUntil(10_000) { vm.timeline.clips.size == 2 }
        near(6000, vm.timeline.durationMs)
        shot("02-editor")
    }

    @Test fun everyButtonChangesTheTimeline() {
        import()
        tap("play")
        ui.waitUntil(15_000) { vm.playheadMs > 800 }
        tap("play")
        scrub(1000); tap("split")
        assertEquals(3, vm.timeline.clips.size)
        tap("undo"); assertEquals(2, vm.timeline.clips.size)
        tap("redo"); assertEquals(3, vm.timeline.clips.size)
        tap("clip0"); tap("delete")
        assertEquals(2, vm.timeline.clips.size)
        near(5000, vm.timeline.durationMs)
        scrub(500); tap("trimStart")
        near(1500, lengths()[0])
        scrub(1000); tap("trimEnd")
        near(1000, lengths()[0])
        tap("clip1"); tap("duplicate")
        assertEquals(3, vm.timeline.clips.size)
        tap("speed"); tap("speed2.0")
        shot("03-speed")
        assertEquals(1, vm.timeline.clips.count { it.speed == 2f })
        tap("mute")
        assertEquals(1, vm.timeline.clips.count { it.muted })
        val before = vm.timeline.clips.map { it.id }
        tap("muteAll")
        assertTrue(vm.timeline.clips.all { it.muted })
        tap("muteAll")
        assertTrue(vm.timeline.clips.none { it.muted })
        assertEquals(before, vm.timeline.clips.map { it.id })
        tap("nextCut")
        tap("prevCut")
        tap("add")
        ui.waitUntil(10_000) { vm.timeline.clips.size == 5 }
        shot("04-added")
    }

    /** Decodes the sound of a video and returns its loudest sample (0 to 32767). */
    private fun loudest(file: File): Int {
        val source = MediaExtractor().apply { setDataSource(file.path) }
        val track = (0 until source.trackCount).first {
            source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
        }
        val format = source.getTrackFormat(track)
        source.selectTrack(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var peak = 0
        var fed = false
        var done = false
        while (!done) {
            if (!fed) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val size = source.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        codec.queueInputBuffer(i, 0, size, source.sampleTime, 0)
                        source.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o >= 0) {
                val samples = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                while (samples.hasRemaining()) peak = maxOf(peak, kotlin.math.abs(samples.get().toInt()))
                codec.releaseOutputBuffer(o, false)
                done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            }
        }
        codec.release()
        source.release()
        return peak
    }

    /** Loudest sample in each 100 ms of a video's sound. */
    private fun levels(file: File): List<Int> {
        val source = MediaExtractor().apply { setDataSource(file.path) }
        val track = (0 until source.trackCount).first {
            source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
        }
        val format = source.getTrackFormat(track)
        source.selectTrack(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val slice = rate / 10 * channels
        val info = MediaCodec.BufferInfo()
        val peaks = mutableListOf<Int>()
        var seen = 0
        var fed = false
        var done = false
        while (!done) {
            if (!fed) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val size = source.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        codec.queueInputBuffer(i, 0, size, source.sampleTime, 0)
                        source.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o >= 0) {
                val samples = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                while (samples.hasRemaining()) {
                    if (seen % slice == 0) peaks += 0
                    peaks[peaks.lastIndex] = maxOf(peaks.last(), kotlin.math.abs(samples.get().toInt()))
                    seen++
                }
                codec.releaseOutputBuffer(o, false)
                done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            }
        }
        codec.release()
        source.release()
        return peaks
    }

    private fun exportTo(name: String): File {
        tap("exportGo")
        ui.waitUntil(120_000) { !vm.exporting }
        val uri = requireNotNull(vm.lastExport) { "export failed: ${vm.message}" }
        val copy = File(app.getExternalFilesDir(null), name)
        app.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
        return copy
    }

    /** What one exported video looks like. */
    private class Movie(file: File) {
        private val r = MediaMetadataRetriever().apply { setDataSource(file.path) }
        private fun number(key: Int) = r.extractMetadata(key)!!.toInt()
        /* Size as a player shows it: portrait files are stored sideways with a rotation tag. */
        private val turned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
        private val stored = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) to
            number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val width = if (turned) stored.second else stored.first
        val height = if (turned) stored.first else stored.second
        val durationMs = number(MediaMetadataRetriever.METADATA_KEY_DURATION).toLong()
        fun frame(ms: Long): Bitmap = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        /** Colour at a point given as fractions of the frame. */
        fun at(ms: Long, x: Float = 0.5f, y: Float = 0.5f): Int =
            frame(ms).let { it.getPixel((it.width * x).toInt(), (it.height * y).toInt()) }
    }

    private fun type(tag: String, text: String) {
        ui.onNodeWithTag(tag).performTextInput(text)
        ui.waitForIdle()
    }

    /** Leaves one 3 second clip of the given colour (0 red, 1 blue). */
    private fun only(index: Int) {
        tap("clip${1 - index}"); tap("delete")
        assertEquals(1, vm.timeline.clips.size)
    }

    private fun addFiles(vararg names: String) {
        val uris = names.map { name ->
            val file = File(app.cacheDir, name)
            instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
            Uri.fromFile(file)
        }
        val data = Intent().apply {
            clipData = ClipData.newRawUri("v", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        }
        Intents.intending(anyIntent()).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, data))
    }

    private fun white(movie: Movie, ms: Long): Int {
        val f = movie.frame(ms)
        var n = 0
        for (x in 0 until f.width step 2) for (y in 0 until f.height step 2) {
            val p = f.getPixel(x, y)
            if (Color.red(p) > 200 && Color.green(p) > 200 && Color.blue(p) > 200) n++
        }
        return n
    }

    @Test fun filtersAndAdjustmentsChangeTheExport() {
        import()
        tap("filter"); tap("filter-mono")
        tap("clip1"); tap("filter-invert")
        shot("06-filters")
        var m = Movie(exportTo("filters.mp4"))
        val grey = m.at(1000)
        assertTrue("mono is not grey", kotlin.math.abs(Color.red(grey) - Color.blue(grey)) < 20)
        val inverted = m.at(4000)
        assertTrue("inverted blue should be yellow", Color.red(inverted) > 180 && Color.blue(inverted) < 80)
        tap("filter-none")
        reveal("brightness")
        ui.onNodeWithTag("brightness").performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        shot("07-adjust")
        m = Movie(exportTo("bright.mp4"))
        assertTrue("brightness did not lift green", Color.green(m.at(4000)) > 70)
    }

    @Test fun textAndFadeShowInTheExport() {
        import()
        tap("text"); type("words", "HELLO"); tap("setText")
        tap("pictureFade")
        scrub(1500)
        ui.onNodeWithTag("caption").assertExists()
        shot("08-text")
        val m = Movie(exportTo("text.mp4"))
        assertTrue("no white text", white(m, 1500) > 50)
        assertTrue("text leaked to the next clip", white(m, 4500) == 0)
        assertTrue("no fade from black", Color.red(m.at(30, 0.1f, 0.1f)) < 80)
        assertTrue("middle should be clear", Color.red(m.at(1500, 0.1f, 0.1f)) > 180)
        assertTrue("no fade to black", Color.red(m.at(2960, 0.1f, 0.1f)) < 80)
    }

    @Test fun rotateFlipCanvasAndSize() {
        addFiles("halves.mp4")
        tap("new")
        ui.waitUntil(20_000) { vm.timeline.clips.size == 1 }
        tap("flip")
        var m = Movie(exportTo("flip.mp4"))
        assertTrue("flip: left should now be black", Color.red(m.at(1000, 0.25f)) < 60)
        assertTrue("flip: right should now be white", Color.red(m.at(1000, 0.75f)) > 190)
        tap("flip"); tap("rotate")
        m = Movie(exportTo("rotate.mp4"))
        assertTrue("rotated video should be tall", m.height > m.width)
        assertTrue("clockwise: white goes to the top", Color.red(m.at(1000, 0.5f, 0.25f)) > 190)
        assertTrue("clockwise: black goes to the bottom", Color.red(m.at(1000, 0.5f, 0.75f)) < 60)
        tap("rotate"); tap("rotate"); tap("rotate")
        tap("canvas"); tap("ratio9:16"); tap("size720")
        shot("09-canvas")
        m = Movie(exportTo("canvas.mp4"))
        assertEquals(720 to 1280, m.width to m.height)
    }

    @Test fun volumeAndMusic() {
        import()
        val full = loudest(exportTo("full.mp4"))
        tap("volume"); tap("volume25")
        tap("clip1"); tap("volume25")
        val low = loudest(exportTo("low.mp4"))
        assertTrue("volume 25% not quieter: $low vs $full", low < full / 2)
        tap("mute"); tap("clip0"); tap("mute")
        val song = File(app.cacheDir, "song.m4a")
        instrumentation.context.assets.open("song.m4a").use { input -> song.outputStream().use { input.copyTo(it) } }
        Intents.intending(hasAction(Intent.ACTION_GET_CONTENT)).respondWith(
            Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(song)))
        )
        tap("addMusic")
        ui.waitUntil(10_000) { vm.timeline.music != null }
        shot("10-music")
        val file = exportTo("music.mp4")
        assertTrue("music missing", loudest(file) > 1000)
        near(6000, Movie(file).durationMs, 300)
        tap("removeMusic")
        assertTrue(vm.timeline.music == null)
    }

    @Test fun photosFreezeFrameAndShare() {
        addFiles("green.png")
        tap("new")
        ui.waitUntil(60_000) { vm.timeline.clips.size == 1 && !vm.busy }
        near(3000, vm.timeline.durationMs)
        addFiles("red.mp4")
        tap("add")
        ui.waitUntil(20_000) { vm.timeline.clips.size == 2 }
        scrub(4000); tap("freeze")
        ui.waitUntil(60_000) { !vm.busy }
        assertEquals(4, vm.timeline.clips.size)
        near(7500, vm.timeline.durationMs, 300)
        shot("11-freeze")
        val m = Movie(exportTo("photo.mp4"))
        near(7500, m.durationMs, 400)
        assertTrue("photo is not green", Color.green(m.at(1500)) > 90 && Color.red(m.at(1500)) < 90)
        assertTrue("frozen frame is not red", Color.red(m.at(4700)) > 180)
        Intents.intending(hasAction(Intent.ACTION_CHOOSER))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))
        tap("share")
        Intents.intended(hasAction(Intent.ACTION_CHOOSER))
    }

    /** Colour of the preview as it is on the screen, at fractions of the canvas. */
    private fun onScreen(x: Float = 0.5f, y: Float = 0.5f): Int {
        ui.waitForIdle()
        Thread.sleep(1200)
        val box = ui.onNodeWithTag("preview").fetchSemanticsNode().boundsInWindow
        val screen = instrumentation.uiAutomation.takeScreenshot()
        return screen.getPixel((box.left + box.width * x).toInt(), (box.top + box.height * y).toInt())
    }

    private fun isColour(pixel: Int, r: Boolean, g: Boolean, b: Boolean) {
        val seen = "saw ${Color.red(pixel)},${Color.green(pixel)},${Color.blue(pixel)}"
        listOf(Color.red(pixel) to r, Color.green(pixel) to g, Color.blue(pixel) to b).forEach { (value, on) ->
            assertTrue(seen, if (on) value > 170 else value < 90)
        }
    }

    @Test fun previewShowsWhatWillExport() {
        import()
        scrub(1500); isColour(onScreen(), true, false, false)
        tap("filter"); tap("filter-invert"); isColour(onScreen(), false, true, true)
        shot("12-preview-invert")
        tap("filter-mono")
        val grey = onScreen()
        assertTrue("preview not grey", kotlin.math.abs(Color.red(grey) - Color.blue(grey)) < 20)
        tap("filter-none"); isColour(onScreen(), true, false, false)
        scrub(4500); isColour(onScreen(), false, false, true)
        addFiles("halves.mp4")
        tap("add")
        ui.waitUntil(20_000) { vm.timeline.clips.size == 3 }
        tap("clip2")
        isColour(onScreen(0.25f), true, true, true); isColour(onScreen(0.75f), false, false, false)
        tap("flip")
        isColour(onScreen(0.25f), false, false, false); isColour(onScreen(0.75f), true, true, true)
        tap("flip"); tap("rotate")
        isColour(onScreen(0.5f, 0.3f), true, true, true); isColour(onScreen(0.5f, 0.7f), false, false, false)
        shot("13-preview-rotate")
        tap("rotate"); tap("rotate"); tap("rotate")
        tap("canvas"); tap("ratio9:16")
        isColour(onScreen(0.25f, 0.5f), true, true, true); isColour(onScreen(0.75f, 0.5f), false, false, false)
        isColour(onScreen(0.25f, 0.1f), false, false, false)
        shot("14-preview-9x16")
    }

    private fun slide(tag: String, value: Float) {
        if (listOf("layer", "key", "curve", "handle", "asset", "mysticker", "blend").any(tag::startsWith) && !exists(tag)) tap("layers")
        if (tag.startsWith("crop")) reveal(tag)
        val node = ui.onNodeWithTag(tag)
        bring(tag, node)
        node.performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        ui.waitForIdle()
    }

    private fun load(name: String) {
        addFiles(name)
        tap("new")
        ui.waitUntil(20_000) { vm.timeline.clips.size == 1 }
    }

    private fun frameCount(file: File): Int {
        val source = MediaExtractor().apply { setDataSource(file.path) }
        val track = (0 until source.trackCount).first {
            source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/")
        }
        source.selectTrack(track)
        var n = 0
        while (source.sampleTime >= 0) { n++; source.advance() }
        source.release()
        return n
    }

    @Test fun cropAndZoomShowInPreviewAndExport() {
        load("box.mp4")
        tap("crop")
        listOf("cropLeft", "cropRight", "cropTop", "cropBottom").forEach { slide(it, 0.25f) }
        // The white box fills exactly the middle half, so cropping to it leaves only white.
        scrub(500)
        isColour(onScreen(0.1f, 0.1f), true, true, true)
        shot("15-crop")
        var m = Movie(exportTo("crop.mp4"))
        assertEquals(320, m.width)
        assertTrue("corner should be white after crop", Color.red(m.at(1000, 0.1f, 0.1f)) > 190)
        listOf("cropLeft", "cropRight", "cropTop", "cropBottom").forEach { slide(it, 0f) }
        tap("crop"); tap("zoom")
        // At x = 0.2 there is black at the start and, once zoomed 1.3 times, white at the end.
        scrub(0); isColour(onScreen(0.2f, 0.5f), false, false, false)
        scrub(2950); isColour(onScreen(0.2f, 0.5f), true, true, true)
        shot("16-zoom")
        m = Movie(exportTo("zoom.mp4"))
        assertTrue("zoom: starts black", Color.red(m.at(0, 0.2f)) < 60)
        assertTrue("zoom: ends white", Color.red(m.at(2900, 0.2f)) > 190)
    }

    @Test fun soundFadesAndExtractedSound() {
        import()
        only(0)
        tap("soundFade")
        var file = exportTo("soundfade.mp4")
        val levels = levels(file)
        assertTrue("start should be quiet: $levels", levels[0] < levels[15] / 3)
        assertTrue("end should be quiet: $levels", levels[levels.size - 2] < levels[15] / 3)
        tap("soundFade")
        tap("extract")
        ui.waitUntil(60_000) { !vm.busy }
        assertTrue("no extracted track: ${vm.message}", vm.timeline.music!!.endsWith(".m4a"))
        assertTrue(vm.timeline.clips.single().muted)
        file = exportTo("extracted.mp4")
        assertTrue("extracted sound is silent", loudest(file) > 500)
    }

    @Test fun frameRateAndBitrate() {
        load("busy60.mp4")
        var file = exportTo("fps-source.mp4")
        val all = frameCount(file)
        assertTrue("60 fps source kept, got $all frames", all in 165..185)
        tap("fps30")
        shot("17-quality")
        val half = frameCount(exportTo("fps30.mp4"))
        assertTrue("30 fps, got $half frames", half in 80..100)
        tap("fps0"); tap("rate0.5")
        val small = exportTo("low.mp4").length()
        tap("rate8.0")
        val large = exportTo("high.mp4").length()
        assertTrue("bitrate had no effect: $small and $large", large > small * 2)
    }

    @Test fun projectsAreSavedAndReopen() {
        File(app.filesDir, "drafts").deleteRecursively()
        import()
        tap("clip0"); tap("flip"); tap("pictureFade")
        val edited = vm.timeline
        assertEquals(edited, Drafts.list(app).single().timeline)
        tap("home")
        assertTrue(vm.timeline.clips.isEmpty())
        shot("18-projects")
        tap("draft0")
        assertEquals(edited, vm.timeline)
        tap("home")
        tap("deleteDraft0")
        assertTrue(Drafts.list(app).isEmpty())
    }

    /** Times per second the sound wave crosses zero upwards, i.e. its pitch in Hz for a pure tone. */
    private fun pitchOf(file: File): Int {
        val source = MediaExtractor().apply { setDataSource(file.path) }
        val track = (0 until source.trackCount).first {
            source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
        }
        val format = source.getTrackFormat(track)
        source.selectTrack(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        val left = mutableListOf<Short>()
        var fed = false
        var done = false
        while (!done) {
            if (!fed) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val size = source.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        codec.queueInputBuffer(i, 0, size, source.sampleTime, 0)
                        source.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o >= 0) {
                val channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val samples = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                var n = 0
                while (samples.hasRemaining()) { val v = samples.get(); if (n++ % channels == 0) left += v }
                codec.releaseOutputBuffer(o, false)
                done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            }
        }
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        codec.release()
        source.release()
        val middle = left.subList(rate / 2, rate * 3 / 2)
        return (1 until middle.size).count { middle[it - 1] < 0 && middle[it] >= 0 }
    }

    @Test fun reverseTurnsAClipBackwards() {
        load("twotone.mp4")
        val before = vm.timeline.clips.single().uri
        tap("reverse")
        ui.waitUntil(90_000) { !vm.busy && vm.timeline.clips.single().uri != before }
        near(3000, vm.timeline.durationMs, 200)
        shot("26-reversed")
        val out = exportTo("reversed.mp4")
        val m = Movie(out)
        assertTrue("should start blue", Color.blue(m.at(500)) > 180 && Color.red(m.at(500)) < 80)
        assertTrue("should end red", Color.red(m.at(2500)) > 180 && Color.blue(m.at(2500)) < 80)
        val loud = soundLevels(app, Uri.fromFile(out).toString(), 100)
        assertTrue("sound should be silent first: $loud", loud.subList(2, 12).max() < 2000)
        assertTrue("sound should come last: $loud", loud.subList(18, 28).min() > 10000)
        tap("undo")
        assertEquals(before, vm.timeline.clips.single().uri)
    }

    @Test fun beatsClipsCutsVideosToTheSong() {
        val click = File(app.cacheDir, "click.m4a")
        instrumentation.context.assets.open("click.m4a").use { input -> click.outputStream().use { input.copyTo(it) } }
        // The video picker keeps the usual red and blue; the music picker gets a click every half second.
        Intents.intending(hasAction(Intent.ACTION_GET_CONTENT)).respondWith(
            Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(click)))
        )
        shot("27-home-tools")
        tap("beatsClips")
        ui.waitUntil(60_000) { vm.timeline.clips.size > 2 }
        assertEquals(8, vm.timeline.clips.size)
        vm.timeline.clips.forEach { near(500, it.durationMs, 80) }
        shot("28-beats-clips")
        val m = Movie(exportTo("beatsclips.mp4"))
        near(4000, m.durationMs, 300)
        assertTrue("first piece should be red", Color.red(m.at(250)) > 180 && Color.blue(m.at(250)) < 80)
        assertTrue("second piece should be blue", Color.blue(m.at(750)) > 180 && Color.red(m.at(750)) < 80)
    }

    @Test fun frameCaptureSavesTheChosenMoment() {
        load("twotone.mp4")
        tap("home")
        tap("frameCapture")
        ui.onNodeWithTag("captureSlider").performSemanticsAction(SemanticsActions.SetProgress) { it(2000f) }
        ui.waitForIdle()
        // The picture on screen has to be the moment that will be saved.
        var seen = 0
        runCatching {
            ui.waitUntil(20_000) {
                if (ui.onAllNodesWithTag("capturePicture").fetchSemanticsNodes().isEmpty()) return@waitUntil false
                val box = ui.onNodeWithTag("capturePicture").fetchSemanticsNode()
                val screen = instrumentation.uiAutomation.takeScreenshot()
                val inWindow = box.boundsInWindow.center
                seen = screen.getPixel(inWindow.x.toInt(), inWindow.y.toInt())
                Color.blue(seen) > 180 && Color.red(seen) < 80
            }
        }
        shot("29-frame-capture")
        assertTrue("preview does not show the moment: ${Integer.toHexString(seen)}", Color.blue(seen) > 180 && Color.red(seen) < 80)
        ui.onNodeWithTag("captureSave").performClick()
        ui.waitUntil(30_000) { !vm.busy && vm.lastCover != null }
        val picture = app.contentResolver.openInputStream(vm.lastCover!!)!!
            .use { android.graphics.BitmapFactory.decodeStream(it) }
        val middle = picture.getPixel(picture.width / 2, picture.height / 2)
        assertTrue("saved the wrong moment", Color.blue(middle) > 180 && Color.red(middle) < 80)
        ui.onNodeWithTag("captureBack").performClick()
    }

    @Test fun roundedMaskCutsTheCorners() {
        import()
        only(0)
        scrub(0)
        tap("layers")
        addLayerFrom("green.png")
        slide("layerScale", 0.5f)
        tap("mask-rounded")
        val m = Movie(exportTo("rounded.mp4"))
        assertTrue("middle lost", Color.green(m.at(1000)) > 150)
        assertTrue("edge lost", Color.green(m.at(1000, 0.5f, 0.262f)) > 150)
        assertTrue("corner not rounded", Color.red(m.at(1000, 0.256f, 0.262f)) > 180)
    }

    @Test fun moreStickersGoOnTheVideo() {
        import()
        only(0)
        scrub(0)
        tap("layers")
        tap("sticker-rocket")
        assertTrue(vm.timeline.layers.single().uri.startsWith("sticker:"))
        slide("layerScale", 0.6f)
        shot("31-sticker")
        val frame = Movie(exportTo("rocket.mp4")).frame(1000)
        var changed = 0
        for (x in 0 until frame.width step 4) for (y in 0 until frame.height step 4) {
            val p = frame.getPixel(x, y)
            if (Color.green(p) > 100 || Color.blue(p) > 100) changed++
        }
        assertTrue("no sticker drawn: $changed", changed > 50)
    }

    @Test fun soundEffectPlaysWhereItWasPut() {
        import()
        tap("muteAll")
        scrub(2000)
        tap("music"); tap("sfx-beep")
        assertEquals(listOf(2000L), vm.timeline.sounds.map { it.startMs })
        shot("32-sound")
        tap("done")
        tap("export")
        val heard = levels(exportTo("beep.mp4"))
        assertTrue("sound before the effect: $heard", heard.subList(2, 18).all { it < 1500 })
        assertTrue("effect missing: $heard", heard.subList(22, 28).all { it > 8000 })
        assertTrue("effect did not stop: $heard", heard.subList(33, 55).all { it < 1500 })
        tap("sound0"); tap("removeSound")
        assertTrue(vm.timeline.sounds.isEmpty())
    }

    @Test fun voiceRecordingLandsOnTheTimeline() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, android.Manifest.permission.RECORD_AUDIO)
        import()
        scrub(1000)
        tap("music"); tap("record")
        assertTrue("not recording: ${vm.message}", vm.recording)
        Thread.sleep(2000)
        tap("record")
        val voice = vm.timeline.sounds.single()
        assertEquals(1000L, voice.startMs)
        assertTrue("recorded ${voice.durationMs} ms", voice.durationMs > 1000)
        tap("done")
        tap("export")
        near(6000, Movie(exportTo("voice.mp4")).durationMs, 300)
    }

    @Test fun overlayFromTheHomePage() {
        addFiles("red.mp4", "green.png")
        tap("overlay")
        ui.waitUntil(20_000) { vm.timeline.layers.size == 1 }
        assertEquals(1, vm.timeline.clips.size)
        shot("33-overlay")
        isColour(Movie(exportTo("overlay.mp4")).at(1000), false, true, false)
    }

    private fun saved(): Bitmap {
        ui.waitUntil(30_000) { !vm.busy }
        val uri = requireNotNull(vm.lastCover) { "not saved: ${vm.message}" }
        return app.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }
    }

    private fun one(name: String) {
        val file = File(app.cacheDir, name)
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        Intents.intending(anyIntent()).respondWith(
            Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
        )
    }

    @Test fun editPhotoSavesTheChanges() {
        one("green.png")
        tap("editPhoto")
        ui.waitUntil(10_000) { exists("photo") }
        tap("photo-invert"); tap("shape1:1")
        shot("34-photo")
        tap("photoSave")
        val picture = saved()
        assertEquals(picture.width, picture.height)
        isColour(picture.getPixel(picture.width / 2, picture.height / 2), true, false, true)
        tap("photoBack")
        assertTrue(exists("new"))
    }

    @Test fun collagePutsPhotosTogether() {
        // Three different files: the picker hands the same one over only once.
        val copies = List(3) { n ->
            val file = File(app.cacheDir, "green$n.png")
            instrumentation.context.assets.open("green.png").use { input -> file.outputStream().use { input.copyTo(it) } }
            Uri.fromFile(file)
        }
        val data = Intent().apply {
            clipData = ClipData.newRawUri("v", copies[0]).apply { copies.drop(1).forEach { addItem(ClipData.Item(it)) } }
        }
        Intents.intending(anyIntent()).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, data))
        tap("collage")
        ui.waitUntil(10_000) { exists("collagePicture") }
        tap("layout-grid")
        shot("35-collage")
        tap("collageSave")
        val picture = saved()
        val side = picture.width
        assertEquals(side, picture.height)
        isColour(picture.getPixel(side / 4, side / 4), false, true, false)
        isColour(picture.getPixel(side * 3 / 4, side / 4), false, true, false)
        isColour(picture.getPixel(side / 2, side * 3 / 4), false, true, false)
        // The white border between the two photos on top.
        isColour(picture.getPixel(side / 2, side / 4), true, true, true)
    }

    @Test fun templateRemakesTheCutWithOtherVideos() {
        import()
        scrub(1000); tap("split")
        tap("saveTemplate")
        tap("home")
        shot("36-templates")
        addFiles("halves.mp4")
        tap("template0")
        ui.waitUntil(20_000) { vm.timeline.clips.size == 3 }
        assertTrue(vm.timeline.clips.all { it.uri.endsWith("halves.mp4") })
        near(1000, lengths()[0])
        tap("home"); tap("deleteTemplate0")
        assertTrue(vm.templates.isEmpty())
    }

    @Test fun motionAndLightEffectsExport() {
        import()
        only(0)
        tap("fx-flash")
        var m = Movie(exportTo("flash.mp4"))
        assertTrue("no flash at the start", Color.green(m.at(0)) > 180)
        isColour(m.at(1500), true, false, false)
        tap("fx-spin")
        m = Movie(exportTo("spin.mp4"))
        // Small and turning at first, so the corner is still empty; full size later.
        isColour(m.at(0, 0.05f, 0.05f), false, false, false)
        isColour(m.at(1500, 0.05f, 0.05f), true, false, false)
        tap("fx-shake"); scrub(500); shot("37-shake")
        near(3000, Movie(exportTo("shake.mp4")).durationMs, 200)
        assertEquals("shake", vm.timeline.clips.single().effect)
    }

    @Test fun mainTrackModeKeepsLayersOnTheirMoment() {
        import()
        scrub(4000)
        tap("layers"); tap("sticker-star")
        tap("done")
        tap("mainTrack")
        assertTrue(vm.timeline.mainTrack)
        tap("done")
        tap("clip0"); tap("delete")
        near(1000, vm.timeline.layers.single().startMs)
        tap("undo")
        near(4000, vm.timeline.layers.single().startMs)
    }

    @Test fun projectFileWithAPasswordAsksForIt() {
        import()
        tap("filePassword")
        type("filePassword", "blue42")
        tap("expiry7")
        tap("package")
        ui.waitUntil(60_000) { !vm.busy }
        val file = requireNotNull(vm.lastPackage) { "not saved: ${vm.message}" }
        tap("home")
        Intents.intending(hasAction(Intent.ACTION_GET_CONTENT))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(file)))
        tap("importProject")
        ui.waitUntil(30_000) { vm.locked != null && !vm.busy }
        type("unlockPassword", "wrong")
        tap("unlock")
        ui.waitUntil(30_000) { vm.message == "Wrong password" }
        shot("38-password")
        ui.onNodeWithTag("unlockPassword").performTextClearance()
        type("unlockPassword", "blue42")
        tap("unlock")
        ui.waitUntil(30_000) { vm.timeline.clips.size == 2 }
    }

    @Test fun keyColourCanBeAnyHue() {
        import()
        only(0)
        scrub(0)
        tap("layers")
        addLayerFrom("green.png")
        slide("keyHue", 120f)
        isColour(Movie(exportTo("key-green.mp4")).at(1000), true, false, false)
        slide("keyHue", 240f)
        isColour(Movie(exportTo("key-blue.mp4")).at(1000), false, true, false)
    }

    @Test fun canvasBackgroundFillsTheBars() {
        import()
        only(0)
        tap("ratio9:16")
        fun top(name: String) = Movie(exportTo(name)).at(1000, 0.5f, 0.05f)
        isColour(top("bg-black.mp4"), false, false, false)
        tap("bg-white")
        isColour(top("bg-white.mp4"), true, true, true)
        tap("bg-blur")
        val blurred = Movie(exportTo("bg-blur.mp4"))
        isColour(blurred.at(1000, 0.5f, 0.05f), true, false, false)
        isColour(blurred.at(1000), true, false, false)
        scrub(1000)
        ui.waitUntil(10_000) { Color.red(onScreen(0.5f, 0.05f)) > 170 }
        shot("39-blurred-background")
    }

    @Test fun mosaicBlurAndMagnifierChangeOnlyTheirPart() {
        load("halves.mp4")
        tap("clip0")
        tap("area-mosaic")
        slide("areaX", 0.525f)
        slide("areaSize", 0.5f)
        val mosaic = Movie(exportTo("mosaic.mp4"))
        // Just left of the edge was white; its block takes the black at its middle.
        isColour(mosaic.at(1000, 0.493f, 0.5f), false, false, false)
        isColour(mosaic.at(1000, 0.493f, 0.1f), true, true, true)
        scrub(1000)
        ui.waitUntil(10_000) { Color.red(onScreen(0.493f, 0.5f)) < 90 }
        shot("40-mosaic")
        tap("area-blur")
        slide("areaX", 0.5f)
        val soft = Movie(exportTo("blur.mp4"))
        val middle = Color.red(soft.at(1000, 0.497f, 0.5f))
        assertTrue("edge is still sharp: $middle", middle in 60..220)
        isColour(soft.at(1000, 0.497f, 0.1f), true, true, true)
    }

    @Test fun magnifierEnlargesTheMiddle() {
        load("box.mp4")
        tap("clip0")
        tap("area-magnify")
        slide("areaSize", 1f)
        val m = Movie(exportTo("magnify.mp4"))
        isColour(m.at(1000, 0.5f, 0.15f), true, true, true)
        isColour(m.at(1000, 0.05f, 0.05f), false, false, false)
        scrub(1000)
        ui.waitUntil(10_000) { Color.red(onScreen(0.5f, 0.15f)) > 170 }
        shot("41-magnifier")
    }

    @Test fun expiredProjectFilesDoNotOpen() {
        import()
        val out = java.io.ByteArrayOutputStream()
        Drafts.pack(ui.activity, vm.timeline, out, "", System.currentTimeMillis() - 1000)
        val failed = runCatching { Drafts.unpack(ui.activity, out.toByteArray().inputStream()) }.exceptionOrNull()
        assertTrue("$failed", failed is Expired)
    }

    private fun answerWith(file: File) = Intents.intending(anyIntent())
        .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(file))))

    @Test fun importedLutRegradesTheClip() {
        import()
        only(0)
        // Swaps red and blue.
        val file = File(app.cacheDir, "swap.cube")
        val lines = StringBuilder("LUT_3D_SIZE 2\n")
        for (b in 0..1) for (g in 0..1) for (r in 0..1) lines.append("$b $g $r\n")
        file.writeText(lines.toString())
        answerWith(file)
        tap("lut-import")
        ui.waitUntil(10_000) { vm.timeline.clips.single().lut.isNotEmpty() }
        isColour(Movie(exportTo("lut.mp4")).at(1000), false, false, true)
        scrub(1000)
        ui.waitUntil(10_000) { Color.blue(onScreen(0.5f, 0.5f)) > 170 }
        shot("42-lut")
    }

    @Test fun pictureBackgroundFillsTheBars() {
        import()
        only(0)
        tap("ratio9:16")
        val file = File(app.cacheDir, "green.png")
        instrumentation.context.assets.open("green.png").use { input -> file.outputStream().use { input.copyTo(it) } }
        answerWith(file)
        tap("bg-picture")
        ui.waitUntil(10_000) { vm.timeline.background.startsWith("picture:") }
        val movie = Movie(exportTo("picture-bg.mp4"))
        isColour(movie.at(1000, 0.5f, 0.05f), false, true, false)
        isColour(movie.at(1000), true, false, false)
        scrub(1000)
        ui.waitUntil(10_000) { Color.green(onScreen(0.5f, 0.05f)) > 150 }
        shot("43-picture-background")
    }

    @Test fun noiseReductionQuietensHissButKeepsTheTone() {
        load("noisy.mp4")
        tap("clip0")
        val before = levels(exportTo("noisy-before.mp4"))
        tap("denoise")
        assertTrue(vm.timeline.clips.single().denoise)
        val after = levels(exportTo("noisy-after.mp4"))
        fun part(all: List<Int>, from: Int) = all.subList(from, from + 6).average()
        // Hiss alone for a second, then a tone for a second, then hiss again.
        assertTrue("hiss ${part(before, 22)} to ${part(after, 22)}", part(after, 22) < part(before, 22) * 0.5)
        assertTrue("tone ${part(before, 12)} to ${part(after, 12)}", part(after, 12) > part(before, 12) * 0.7)
    }

    @Test fun layerRotatesAndFadesBetweenKeyframes() {
        import()
        only(0)
        scrub(0)
        tap("layers")
        addLayerFrom("green.png")
        slide("layerTurn", 90f)
        val turned = Movie(exportTo("turned.mp4"))
        // On its side the picture reaches further down and less far across.
        isColour(turned.at(1000, 0.5f, 0.8f), false, true, false)
        isColour(turned.at(1000, 0.67f, 0.5f), true, false, false)
        scrub(0); tap("keyframe")
        scrub(2000); slide("layerOpacity", 0f)
        assertEquals(2, vm.timeline.layers.single().keys.size)
        tap("curve1")
        assertEquals("0.42:0:1:1", vm.timeline.layers.single().curve)
        slide("handle0", 0.8f)
        assertEquals("0.8:0.0:1.0:1.0", vm.timeline.layers.single().curve)
        val faded = Movie(exportTo("faded.mp4"))
        isColour(faded.at(0), false, true, false)
        isColour(faded.at(2500), true, false, false)
        shot("44-keyframes")
    }

    @Test fun slideAndZoomEffectsExport() {
        import()
        only(0)
        tap("fx-left")
        var m = Movie(exportTo("from-left.mp4"))
        isColour(m.at(0), false, false, false)
        isColour(m.at(1500), true, false, false)
        tap("fx-zoomout")
        m = Movie(exportTo("zoom-out.mp4"))
        isColour(m.at(0, 0.05f, 0.05f), false, false, false)
        isColour(m.at(1500, 0.05f, 0.05f), true, false, false)
    }

    @Test fun zipOfAssetsGivesAFontAStickerAndALut() {
        import()
        only(0)
        scrub(0)
        val face = File("/system/fonts").listFiles()!!.first {
            it.name.startsWith("DancingScript") || it.name.startsWith("CutiveMono") || it.name.startsWith("ComingSoon")
        }
        val zip = File(app.cacheDir, "assets.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
            fun put(name: String, bytes: ByteArray) {
                out.putNextEntry(java.util.zip.ZipEntry(name)); out.write(bytes); out.closeEntry()
            }
            put("pack/script.ttf", face.readBytes())
            put("pack/green.png", instrumentation.context.assets.open("green.png").use { it.readBytes() })
            val lut = StringBuilder("LUT_3D_SIZE 2\n")
            for (b in 0..1) for (g in 0..1) for (r in 0..1) lut.append("$r $g $b\n")
            put("pack/same.cube", lut.toString().toByteArray())
            put("pack/notes.txt", "ignored".toByteArray())
        }
        val luts = vm.luts.size
        answerWith(zip)
        tap("asset-import")
        ui.waitUntil(10_000) { vm.message == "Added 3" }
        assertEquals(1, vm.fonts.size)
        assertEquals(1, vm.stickers.size)
        assertEquals(luts + 1, vm.luts.size)
        tap("mysticker-0")
        ui.waitUntil(10_000) { vm.timeline.layers.size == 1 }
        isColour(Movie(exportTo("my-sticker.mp4")).at(1000), false, true, false)
        tap("removeLayer")
        tap("done")
        tap("text")
        type("words", "GlassCut gg")
        tap("setText")
        shot("45a-caption-typed")
        assertEquals("GlassCut gg", vm.timeline.clips.single().text)
        val plain = Movie(exportTo("plain-font.mp4")).frame(1000)
        tap("font-0")
        assertTrue(vm.timeline.clips.single().font.isNotEmpty())
        val styled = Movie(exportTo("new-font.mp4")).frame(1000)
        var differ = 0
        for (x in 0 until plain.width) for (y in 0 until plain.height) {
            if (kotlin.math.abs(Color.green(plain.getPixel(x, y)) - Color.green(styled.getPixel(x, y))) > 100) differ++
        }
        assertTrue("the caption looks the same: $differ", differ > 200)
        shot("45-font")
    }

    @Test fun blendModesMixTheLayerWithTheVideo() {
        import()
        only(0)
        scrub(0)
        tap("layers")
        addLayerFrom("green.png")
        // Red under green: multiplying leaves black, screening gives orange-yellow.
        tap("blend-multiply")
        var m = Movie(exportTo("multiply.mp4"))
        isColour(m.at(1000), false, false, false)
        isColour(m.at(1000, 0.05f, 0.05f), true, false, false)
        scrub(1000)
        ui.waitUntil(10_000) { Color.red(onScreen(0.5f, 0.5f)) < 90 }
        shot("46-multiply")
        tap("blend-screen")
        m = Movie(exportTo("screen.mp4"))
        val p = m.at(1000)
        assertTrue("saw ${Color.red(p)},${Color.green(p)},${Color.blue(p)}", Color.red(p) > 200 && Color.green(p) > 140 && Color.blue(p) < 90)
        isColour(m.at(1000, 0.05f, 0.05f), true, false, false)
    }

    /** Fails if anything between the system bars has a colour, apart from rows given to [skip]. */
    private fun greys(name: String, skip: IntRange = IntRange.EMPTY) {
        shot("tour-$name")
        val screen = instrumentation.uiAutomation.takeScreenshot()
        var coloured = 0
        var where = ""
        for (y in screen.height / 18 until screen.height * 91 / 100) {
            if (y in skip) continue
            for (x in 0 until screen.width) {
                val p = screen.getPixel(x, y)
                val most = maxOf(Color.red(p), Color.green(p), Color.blue(p))
                val least = minOf(Color.red(p), Color.green(p), Color.blue(p))
                if (most - least > 24) {
                    coloured++
                    where = "$x,$y is ${Color.red(p)},${Color.green(p)},${Color.blue(p)}"
                }
            }
        }
        assertTrue("$name has $coloured coloured pixels, such as $where", coloured < 40)
    }

    @Test fun teleprompterRecordsAVideoWhileTheScriptScrolls() {
        for (permission in listOf(android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO)) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, permission)
        }
        app.getSharedPreferences("prompter", 0).edit().clear().commit()
        tap("teleprompter")
        ui.waitUntil(30_000) {
            exists("prompterRecord") &&
                SemanticsProperties.Disabled !in ui.onNodeWithTag("prompterRecord").fetchSemanticsNode().config
        }
        ui.onNodeWithTag("prompterScript").performTextInput((1..60).joinToString("\n") { "Line number $it" })
        closeSoftKeyboard()
        ui.waitForIdle()
        shot("tour-teleprompter")
        ui.onNodeWithTag("prompterRecord").performClick()
        fun scrolled() = ui.onNodeWithTag("prompterScroll").fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()
        val end = System.currentTimeMillis() + 4000
        ui.waitUntil(20_000) { System.currentTimeMillis() > end }
        assertTrue("the script did not scroll: ${scrolled()}", scrolled() > 50f)
        shot("36-teleprompter-recording")
        val time = ui.onNodeWithTag("prompterTime").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        assertTrue("the timer shows $time after 4 seconds", time in listOf("0:03", "0:04", "0:05", "0:06"))
        // 40 dp a second for about 4 seconds.
        val dp = scrolled() / app.resources.displayMetrics.density
        assertTrue("scrolled $dp dp in about 4 seconds at 40 dp a second", dp in 90f..260f)
        ui.onNodeWithTag("prompterRecord").performClick()
        ui.waitUntil(30_000) { vm.timeline.clips.size == 1 }
        assertTrue("recording too short: ${vm.timeline.durationMs}", vm.timeline.durationMs > 1500)
        ui.waitUntil(10_000) { exists("export") }
        shot("37-teleprompter-project")
    }

    @Test fun aProjectWrittenOutsideTheAppOpensAndStaysEditable() {
        val file = File(app.cacheDir, "outside.zip")
        instrumentation.context.assets.open("outside.zip").use { input -> file.outputStream().use { input.copyTo(it) } }
        answerWith(file)
        tap("importProject")
        ui.waitUntil(20_000) { vm.timeline.clips.size == 1 }
        assertEquals(2, vm.timeline.titles.size)
        assertEquals(500L, vm.timeline.sounds.single().fromMs)
        assertEquals(3, vm.timeline.clips.single().keys.size)
        ui.waitUntil(10_000) { exists("shownTitle0") }
        shot("38-outside-project")
        tap("export")
        val movie = Movie(exportTo("outside.mp4"))
        // Left white and right black at first; after the keyframes move it right, the other way round.
        isColour(movie.at(500, 0.25f, 0.5f), true, true, true)
        isColour(movie.at(500, 0.75f, 0.5f), false, false, false)
        isColour(movie.at(2200, 0.25f, 0.5f), false, false, false)
        isColour(movie.at(2200, 0.75f, 0.5f), true, true, true)
        fun reddish(ms: Long): Int {
            val frame = movie.frame(ms)
            var count = 0
            for (x in 0 until frame.width step 2) for (y in 0 until frame.height / 2 step 2) {
                val p = frame.getPixel(x, y)
                if (Color.red(p) > 150 && Color.green(p) < 90 && Color.blue(p) < 90) count++
            }
            return count
        }
        assertTrue("the red title is missing: ${reddish(500)}", reddish(500) > 100)
        assertTrue("the red title should have gone: ${reddish(1800)}", reddish(1800) < 20)
        // Still editable: move the first title and add an effect.
        ui.runOnUiThread {
            vm.titleId = 2
            vm.editTitle { it.copy(y = 0f) }
            vm.playheadMs = 200
            vm.addHit("punch", 1f, 300)
        }
        ui.waitForIdle()
        assertEquals(0f, vm.timeline.titles.first().y)
        assertEquals(2, vm.timeline.clips.single().hits.size)
        tap("text")
        tap("textFree")
        ui.waitUntil(5000) { exists("titleText") }
        shot("39-free-text")
    }

    /** Writes a project file the way tools/make_project.py does and opens it. */
    private fun openOutside(json: String, vararg assets: String) {
        val file = File(app.cacheDir, "proof.zip")
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("project.json"))
            zip.write(json.toByteArray())
            assets.forEachIndexed { i, name ->
                zip.putNextEntry(java.util.zip.ZipEntry("media_$i"))
                instrumentation.context.assets.open(name).use { it.copyTo(zip) }
            }
        }
        answerWith(file)
        tap("importProject")
        ui.waitUntil(20_000) { vm.timeline.clips.isNotEmpty() }
    }

    private fun count(frame: Bitmap, matches: (Int, Int, Int) -> Boolean): Int {
        var found = 0
        for (x in 0 until frame.width) for (y in 0 until frame.height) {
            val p = frame.getPixel(x, y)
            if (matches(Color.red(p), Color.green(p), Color.blue(p))) found++
        }
        return found
    }

    private val white = { r: Int, g: Int, b: Int -> r > 200 && g > 200 && b > 200 }

    @Test fun zoomTurnAndTimedEffectsReachTheExport() {
        // A white box a quarter of the frame. It doubles in size, then turns on its side.
        openOutside(
            """{"clips":[{"id":1,"uri":"media_0","source":3000,"muted":true,
                "keys":[{"at":0},{"at":500},{"at":900,"zoom":1.5},{"at":1200,"zoom":1.5},{"at":1600,"turn":90}],
                "hits":[{"kind":"punch","at":2000,"length":600,"strength":2.0},{"kind":"flash","at":2700,"length":250}]}]}""",
            "box.mp4",
        )
        tap("export")
        val movie = Movie(exportTo("moves.mp4"))
        val plain = count(movie.frame(200), white)
        val zoomed = count(movie.frame(1100), white)
        assertTrue("zoom: $plain then $zoomed", zoomed > plain * 2)
        // Turned on its side, the wide box is tall: it reaches higher than before.
        isColour(movie.at(200, 0.5f, 0.12f), false, false, false)
        isColour(movie.at(1900, 0.5f, 0.12f), true, true, true)
        val punched = count(movie.frame(2040), white)
        val settled = count(movie.frame(2650), white)
        assertTrue("punch: $punched against $settled", punched > settled * 13 / 10)
        isColour(movie.at(2710, 0.3f, 0.05f), true, true, true)
        isColour(movie.at(2990, 0.3f, 0.05f), false, false, false)
    }

    @Test fun styledTextAndSoundLevelsReachTheExport() {
        openOutside(
            """{"clips":[{"id":1,"uri":"media_0","source":3000,"muted":true}],
                "titles":[{"id":2,"text":"AAAA BBBB","start":0,"length":3000,"size":0.2,"color":"#FF0000,#00FF00",
                           "outline":0.05,"glow":0.2,"spacing":0.1,"shadow":true,"anim":"fade"}],
                "sounds":[{"id":3,"uri":"media_1","start":0,"length":2000,"from":0,"fadeIn":1000,
                           "points":[[0,1.0],[1500,1.0],[1600,0.0]]}]}""",
            "box.mp4", "song.m4a",
        )
        tap("export")
        val file = exportTo("title-styles.mp4")
        val movie = Movie(file)
        val red = { r: Int, g: Int, b: Int -> r > 150 && g < 100 && b < 100 }
        val green = { r: Int, g: Int, b: Int -> g > 150 && r < 100 && b < 100 }
        val shown = movie.frame(1000)
        assertTrue("first word is not red", count(shown, red) > 100)
        assertTrue("second word is not green", count(shown, green) > 100)
        assertTrue("the text did not fade in", count(movie.frame(0), red) < count(shown, red) / 4)
        val levels = soundLevels(app, Uri.fromFile(file).toString(), 100)
        fun level(from: Int, to: Int) = (from until minOf(to, levels.size)).map { levels[it].toDouble() }.average()
        val full = level(11, 14)
        assertTrue("no fade in: ${level(0, 2)} against $full", level(0, 2) < full * 0.4)
        assertTrue("volume points ignored: ${level(17, 19)} against $full", level(17, 19) < full * 0.15)
        shot("40-styled-text")
    }

    @Test fun aLongerTransitionAndTheSmallFileToSendBack() {
        openOutside(
            """{"clips":[{"id":1,"uri":"media_0","source":3000},{"id":2,"uri":"media_1","source":3000,"transition":"dissolve"}]}""",
            "red.mp4", "blue.mp4",
        )
        ui.runOnUiThread { vm.cutId = 2; vm.setTransitionLength(1500) }
        ui.waitForIdle()
        tap("project")
        tap("sendBack")
        ui.waitUntil(20_000) { !vm.busy && vm.lastPackage != null }
        val entries = HashMap<String, String>()
        java.util.zip.ZipInputStream(app.contentResolver.openInputStream(vm.lastPackage!!)!!).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes().decodeToString()
            }
        }
        assertEquals(setOf("project.json", "changes.txt"), entries.keys)
        assertTrue(entries.getValue("changes.txt"), "clip 2: transitionMs 500 -> 1500" in entries.getValue("changes.txt"))
        assertTrue("phone paths went out", "/data/" !in entries.getValue("project.json"))
        assertTrue(org.json.JSONObject(entries.getValue("project.json")).getJSONObject("files").getLong("media_0") > 0)
        tap("export")
        val movie = Movie(exportTo("long.mp4"))
        // A second after the cut the old picture still shows through; the usual half second would be over.
        val mixed = movie.at(4000)
        assertTrue("no long transition: ${Color.red(mixed)},${Color.blue(mixed)}", Color.red(mixed) > 40 && Color.blue(mixed) > 100)
    }

    /** Loudness of [file] between two moments, in milliseconds. */
    private fun loudness(file: File, from: Int, to: Int): Double {
        val levels = soundLevels(app, Uri.fromFile(file).toString(), 100)
        return (from / 100 until minOf(to / 100, levels.size)).map { levels[it].toDouble() }.average()
    }

    @Test fun musicAndClipSoundHaveVolumeAndFades() {
        openOutside(
            """{"clips":[{"id":1,"uri":"media_0","source":3000,"muted":true}],"music":"media_1"}""",
            "box.mp4", "song.m4a",
        )
        tap("export")
        val plain = exportTo("music-plain.mp4")
        val full = loudness(plain, 500, 1500)
        ui.runOnUiThread { vm.editMusic { it.copy(musicVolume = 0.4f, musicFadeOutMs = 1000) } }
        ui.waitForIdle()
        tap("export")
        val quiet = exportTo("music-quiet.mp4")
        val middle = loudness(quiet, 500, 1500)
        assertTrue("music volume: $middle of $full", middle > full * 0.25 && middle < full * 0.55)
        assertTrue("music fade out: ${loudness(quiet, 2700, 3000)} of $middle", loudness(quiet, 2700, 3000) < middle * 0.35)
        // The song is two seconds long and goes round again under the last second.
        assertTrue("music did not repeat", loudness(quiet, 2000, 2300) > middle * 0.4)
    }

    @Test fun clipSoundFollowsItsVolumeKeys() {
        openOutside("""{"clips":[{"id":1,"uri":"media_0","source":3000,"volumePoints":[[0,1.0],[1400,1.0],[1600,0.1]]}]}""", "red.mp4")
        tap("export")
        val file = exportTo("clip-keys.mp4")
        val before = loudness(file, 500, 1300)
        assertTrue("no key: ${loudness(file, 1900, 2700)} of $before", loudness(file, 1900, 2700) < before * 0.3)
    }

    @Test fun soundsAreSplitAndDraggedOnTheTimeline() {
        openOutside(
            """{"clips":[{"id":1,"uri":"media_0","source":3000}],
                "sounds":[{"id":2,"uri":"media_1","start":0,"length":2000}],
                "titles":[{"id":3,"text":"Drag me","start":0,"length":1000}]}""",
            "box.mp4", "song.m4a",
        )
        tap("titleBar0")
        tap("done")
        ui.onNodeWithTag("titleBar0").performTouchInput { swipe(center, center + Offset(200f, 0f), 400) }
        ui.waitForIdle()
        assertTrue("text not moved: ${vm.timeline.titles[0].startMs}", vm.timeline.titles[0].startMs > 300)
        tap("sound0")
        scrub(1000)
        tap("splitSound")
        assertEquals(listOf(0L, 1000L), vm.timeline.sounds.map { it.startMs })
        assertEquals(listOf(0L, 1000L), vm.timeline.sounds.map { it.fromMs })
        tap("done")
        ui.onNodeWithTag("sound1").performTouchInput { swipe(center, center + Offset(150f, 0f), 400) }
        ui.waitForIdle()
        assertTrue("sound not moved: ${vm.timeline.sounds[1].startMs}", vm.timeline.sounds[1].startMs > 1200)
        shot("46-sound-and-text-lanes")
    }

    @Test fun popAndRiseMoveTheTextAsItAppears() {
        openOutside(
            """{"clips":[{"id":1,"uri":"media_0","source":3000,"muted":true}],
                "titles":[{"id":2,"text":"POP","start":0,"length":1500,"size":0.2,"color":"#00FF00","anim":"pop"},
                          {"id":3,"text":"RISE","start":1500,"length":1500,"size":0.2,"color":"#00FF00","anim":"rise"}]}""",
            "blue.mp4",
        )
        tap("export")
        val movie = Movie(exportTo("pop-rise.mp4"))
        /** Left, right and average height of the green letters. */
        fun letters(ms: Long): Triple<Int, Int, Double> {
            val frame = movie.frame(ms)
            var left = frame.width
            var right = 0
            var sum = 0L
            var found = 0
            for (x in 0 until frame.width) for (y in 0 until frame.height) {
                val p = frame.getPixel(x, y)
                if (Color.green(p) > 60 && Color.red(p) < 120) {
                    left = minOf(left, x); right = maxOf(right, x); sum += y; found++
                }
            }
            assertTrue("no text at $ms", found > 20)
            return Triple(left, right, sum.toDouble() / found)
        }
        val small = letters(33)
        val grown = letters(800)
        assertTrue("no pop: $small then $grown", small.second - small.first < (grown.second - grown.first) * 0.85)
        val low = letters(1600)
        val high = letters(2300)
        assertTrue("no rise: ${low.third} then ${high.third}", low.third > high.third + 4)
    }

    @Test fun everyScreenIsBlackWhiteAndGrey() {
        ui.runOnUiThread {
            vm.drafts.toList().forEach { vm.deleteDraft(it.id) }
            vm.templates.toList().forEach { vm.deleteTemplate(it.id) }
        }
        greys("home")

        val plain = File(app.cacheDir, "plain.png")
        val picture = android.graphics.Bitmap.createBitmap(640, 360, android.graphics.Bitmap.Config.ARGB_8888)
        picture.eraseColor(Color.LTGRAY)
        plain.outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        answerWith(plain)
        tap("editPhoto")
        ui.waitUntil(10_000) { exists("photo") }
        greys("edit-photo")
        tap("photoBack")
        addFiles("halves.mp4")
        tap("frameCapture")
        ui.waitUntil(10_000) { exists("capturePicture") }
        greys("frame-capture")
        tap("captureBack")
        // The picker drops repeats, so the second picture is its own file.
        val other = File(app.cacheDir, "plain2.png").also { plain.copyTo(it, overwrite = true) }
        val two = ClipData.newRawUri("p", Uri.fromFile(plain)).apply { addItem(ClipData.Item(Uri.fromFile(other))) }
        Intents.intending(anyIntent()).respondWith(
            Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().apply { clipData = two })
        )
        tap("collage")
        ui.waitUntil(10_000) { exists("collagePicture") }
        greys("collage")
        tap("collageBack")

        load("halves.mp4")
        tap("clip0")
        greys("editor")
        listOf(
            "canvas", "project", "export", "filter", "trim", "fx", "area", "speed", "volume", "fade", "crop",
            "voice", "text", "music",
        ).forEach {
            tap(it)
            greys(it)
        }
        tap("layers")
        // The stickers are pictures the person adds, and keep their colours.
        val stickers = ui.onNodeWithTag("sticker-star").fetchSemanticsNode().boundsInWindow
        greys("layers", stickers.top.toInt()..stickers.bottom.toInt())
        tap("done")
        tap("area")
        assertTrue(exists("area-mosaic"))
        tap("area-blur")
        greys("mosaic")
        tap("done")
        // The controls of one layer, using a grey picture.
        answerWith(plain)
        tap("layers")
        tap("addLayer")
        ui.waitUntil(10_000) { vm.timeline.layers.size == 1 }
        val row = ui.onNodeWithTag("sticker-star").fetchSemanticsNode().boundsInWindow
        greys("layer-controls", row.top.toInt()..row.bottom.toInt())
        tap("done")
        scrub(1500)
        tap("split")
        tap("cut1")
        greys("transition")
        tap("home")
        assertTrue(exists("draft0"))
        greys("home-with-project")
    }

    @Test fun transitionsShowInPreviewAndExport() {
        import()
        tap("cut1"); tap("tr-dissolve")
        assertEquals("dissolve", vm.timeline.clips[1].transition)
        tap("done")
        scrub(3250)
        Thread.sleep(1500)
        val mixed = onScreen()
        assertTrue("not mixed: ${Integer.toHexString(mixed)}", Color.red(mixed) in 60..200 && Color.blue(mixed) in 60..200)
        shot("30-dissolve")

        fun render(kind: String): Movie {
            tap("cut1"); tap("tr-$kind"); tap("done")
            tap("export")
            return Movie(exportTo("tr-$kind.mp4"))
        }
        fun seen(movie: Movie, ms: Long, x: Float = 0.5f) = movie.at(ms, x).let {
            Triple(Color.red(it), Color.green(it), Color.blue(it))
        }
        render("dissolve").let {
            near(6000, it.durationMs, 250)
            val (r, _, b) = seen(it, 3250)
            assertTrue("dissolve $r $b", r in 60..200 && b in 60..200)
            isColour(it.at(2800), true, false, false)
            isColour(it.at(3700), false, false, true)
        }
        render("black").let {
            val (r, _, b) = seen(it, 3010)
            assertTrue("black dip $r $b", r < 60 && b < 60)
            isColour(it.at(2500), true, false, false)
            isColour(it.at(3500), false, false, true)
        }
        render("white").let {
            val (r, g, b) = seen(it, 3010)
            assertTrue("white dip $r $g $b", r > 190 && g > 190 && b > 190)
        }
        // Half way, the old red picture has slid left, or been wiped from the left.
        render("slide").let {
            isColour(it.at(3250, 0.25f), true, false, false)
            isColour(it.at(3250, 0.75f), false, false, true)
        }
        render("wipe").let {
            isColour(it.at(3250, 0.25f), false, false, true)
            isColour(it.at(3250, 0.75f), true, false, false)
        }
        render("zoom").let {
            val (r, _, b) = seen(it, 3250)
            assertTrue("zoom $r $b", r in 60..200 && b in 60..200)
        }
        tap("undo")
        assertEquals("wipe", vm.timeline.clips[1].transition)
    }

    @Test fun voiceAndSpeedCurve() {
        import()
        only(0)
        val normal = pitchOf(exportTo("voice-normal.mp4"))
        near(440, normal.toLong(), 25)
        tap("voice"); tap("pitch1.5")
        val high = pitchOf(exportTo("voice-high.mp4"))
        near(660, high.toLong(), 45)
        tap("pitch1.0"); tap("speed")
        slide("curve2", 4f); slide("curve3", 4f); slide("curve4", 4f)
        assertTrue(vm.timeline.durationMs < 2200)
        shot("19-curve")
        val m = Movie(exportTo("curve.mp4"))
        near(vm.timeline.durationMs, m.durationMs, 200)
        tap("noCurve")
        near(3000, vm.timeline.durationMs)
    }

    @Test fun textStyleAndAnimation() {
        import()
        only(1)
        tap("text"); type("words", "HELLO"); tap("setText")
        tap("textSize2"); tap("place-top"); tap("color-yellow"); tap("textFadeIn")
        scrub(2000)
        shot("20-text-style")
        val m = Movie(exportTo("styled.mp4"))
        fun yellow(ms: Long, fromY: Float, toY: Float): Int {
            val f = m.frame(ms)
            var n = 0
            for (x in 0 until f.width step 2) for (y in (f.height * fromY).toInt() until (f.height * toY).toInt() step 2) {
                val p = f.getPixel(x, y)
                if (Color.red(p) > 180 && Color.green(p) > 180 && Color.blue(p) < 100) n++
            }
            return n
        }
        assertTrue("no yellow text at the top", yellow(2000, 0f, 0.4f) > 100)
        assertEquals("text outside the top", 0, yellow(2000, 0.5f, 1f))
        assertEquals("text should not be visible yet", 0, yellow(0, 0f, 1f))
    }

    @Test fun beatsAndTimelineZoom() {
        import()
        scrub(1000); tap("beat")
        assertEquals(listOf(1000L), vm.timeline.beats)
        tap("beat")
        assertTrue(vm.timeline.beats.isEmpty())
        val click = File(app.cacheDir, "click.m4a")
        instrumentation.context.assets.open("click.m4a").use { input -> click.outputStream().use { input.copyTo(it) } }
        Intents.intending(hasAction(Intent.ACTION_GET_CONTENT)).respondWith(
            Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(click)))
        )
        tap("addMusic")
        ui.waitUntil(10_000) { vm.timeline.music != null }
        tap("autoBeats")
        ui.waitUntil(30_000) { !vm.busy && vm.timeline.beats.isNotEmpty() }
        val beats = vm.timeline.beats
        assertEquals("beats: $beats", 8, beats.size)
        beats.forEachIndexed { i, at -> near(500L * i, at, 80) }
        shot("21-beats")
        tap("done")
        fun width() = ui.onNodeWithTag("clip0").fetchSemanticsNode().size.width
        val narrow = width()
        ui.onNodeWithTag("scrub").performTouchInput {
            val step = Offset(width / 10f, 0f)
            pinch(center - step, center - step * 4f, center + step, center + step * 4f)
        }
        ui.waitForIdle()
        assertTrue("pinch did not zoom: $narrow to ${width()}", width() > narrow * 2)
        shot("22-timeline-zoomed")
        // Sliding the timeline moves through the video.
        scrub(3000)
        ui.onNodeWithTag("scrub").performTouchInput { swipe(center, center.copy(x = center.x + width / 4f), 500) }
        ui.waitForIdle()
        assertTrue("sliding did not go back: ${vm.playheadMs}", vm.playheadMs < 2900)
    }

    @Test fun dragToTrimAndReorder() {
        import()
        tap("clip0")
        val width = ui.onNodeWithTag("clip0").fetchSemanticsNode().size.width.toFloat()
        ui.onNodeWithTag("handleRight", useUnmergedTree = true)
            .performTouchInput { swipe(center, center.copy(x = center.x - width / 3), 600) }
        ui.waitForIdle()
        near(2000, lengths()[0], 350)
        val trimmed = lengths()[0]
        ui.onNodeWithTag("handleLeft", useUnmergedTree = true)
            .performTouchInput { swipe(center, center.copy(x = center.x + width / 4), 600) }
        ui.waitForIdle()
        assertTrue("left edge did not trim: ${lengths()}", lengths()[0] < trimmed - 200)
        assertEquals(2, vm.timeline.clips.size)
        val first = vm.timeline.clips[0].id
        val tile = ui.onNodeWithTag("clip0").fetchSemanticsNode().size.width.toFloat()
        ui.onNodeWithTag("clip0").performTouchInput {
            down(center)
            advanceEventTime(1200)
            repeat(10) { moveBy(Offset(tile / 10 * 1.2f, 0f)) }
            up()
        }
        ui.waitForIdle()
        shot("23-dragged")
        assertEquals("clip did not move", first, vm.timeline.clips[1].id)
    }

    @Test fun coverPictureHasTheEdits() {
        load("halves.mp4")
        tap("flip"); tap("cover")
        ui.waitUntil(60_000) { !vm.busy }
        val uri = requireNotNull(vm.lastCover) { "no cover: ${vm.message}" }
        val picture = app.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }
        assertTrue(Color.red(picture.getPixel(picture.width / 4, picture.height / 2)) < 60)
        assertTrue(Color.red(picture.getPixel(picture.width * 3 / 4, picture.height / 2)) > 190)
    }

    @Test fun projectFileOpensWithoutTheOriginals() {
        import()
        tap("clip0"); tap("flip")
        val before = vm.timeline
        tap("package")
        ui.waitUntil(60_000) { !vm.busy }
        val zip = requireNotNull(vm.lastPackage) { "not saved: ${vm.message}" }
        tap("home")
        File(app.filesDir, "drafts").deleteRecursively()
        listOf("red.mp4", "blue.mp4").forEach { assertTrue(File(app.cacheDir, it).delete()) }
        Intents.intending(hasAction(Intent.ACTION_GET_CONTENT))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(zip)))
        tap("importProject")
        ui.waitUntil(60_000) { vm.timeline.clips.size == 2 }
        assertEquals(before.clips.map { it.copy(uri = "") }, vm.timeline.clips.map { it.copy(uri = "") })
        near(6000, Movie(exportTo("moved.mp4")).durationMs, 300)
    }

    private fun addLayerFrom(name: String) {
        val file = File(app.cacheDir, name)
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        Intents.intending(anyIntent()).respondWith(
            Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
        )
        val before = vm.timeline.layers.size
        tap("addLayer")
        ui.waitUntil(10_000) { vm.timeline.layers.size == before + 1 }
    }

    @Test fun photoLayerMaskChromaOpacityAndTime() {
        import()
        only(0)
        scrub(0)
        tap("layers")
        addLayerFrom("green.png")
        slide("layerScale", 0.5f)
        scrub(500)
        isColour(onScreen(), false, true, false)
        shot("24-layer")
        var m = Movie(exportTo("layer.mp4"))
        assertTrue("layer missing", Color.green(m.at(1000)) > 150 && Color.red(m.at(1000)) < 90)
        assertTrue("layer too big", Color.red(m.at(1000, 0.1f, 0.5f)) > 180)
        tap("mask-circle")
        m = Movie(exportTo("circle.mp4"))
        assertTrue("circle lost its middle", Color.green(m.at(1000)) > 150)
        // Just inside the corner of the layer's box, outside the circle.
        assertTrue("corner not masked", Color.red(m.at(1000, 0.27f, 0.27f)) > 180)
        tap("mask-none"); tap("chroma-green")
        m = Movie(exportTo("chroma.mp4"))
        assertTrue("green not removed", Color.red(m.at(1000)) > 180 && Color.green(m.at(1000)) < 90)
        tap("chroma-none"); slide("layerOpacity", 0.5f)
        m = Movie(exportTo("half.mp4"))
        val mixed = m.at(1000)
        assertTrue("not half see-through", Color.red(mixed) in 60..220 && Color.green(mixed) in 40..200)
        slide("layerOpacity", 1f)
        scrub(1000); tap("startHere")
        m = Movie(exportTo("timed.mp4"))
        assertTrue("showed too early", Color.green(m.at(300)) < 90)
        assertTrue("missing later", Color.green(m.at(2000)) > 150)
        tap("removeLayer")
        assertTrue(vm.timeline.layers.isEmpty())
    }

    @Test fun videoLayerStickerAndKeyframes() {
        import()
        only(0)
        scrub(0)
        tap("layers")
        addLayerFrom("blue.mp4")
        var m = Movie(exportTo("pip.mp4"))
        assertTrue("video layer missing", Color.blue(m.at(1000)) > 150)
        assertTrue("main video hidden", Color.red(m.at(1000, 0.1f, 0.1f)) > 180)
        scrub(0); slide("layerX", -0.6f); tap("keyframe")
        scrub(2000); slide("layerX", 0.6f)
        assertEquals(2, vm.timeline.layers.single().keys.size)
        m = Movie(exportTo("moving.mp4"))
        assertTrue("should start on the left", Color.blue(m.at(0, 0.2f)) > 150 && Color.blue(m.at(0, 0.8f)) < 90)
        assertTrue("should end on the right", Color.blue(m.at(2500, 0.8f)) > 150 && Color.blue(m.at(2500, 0.2f)) < 90)
        tap("removeLayer")
        scrub(0); tap("sticker-star")
        shot("25-sticker")
        m = Movie(exportTo("sticker.mp4"))
        val f = m.frame(1000)
        var yellow = 0
        for (x in 0 until f.width step 2) for (y in 0 until f.height step 2) {
            val p = f.getPixel(x, y)
            if (Color.red(p) > 180 && Color.green(p) > 140 && Color.blue(p) < 110) yellow++
        }
        assertTrue("no star: $yellow", yellow > 100)
    }

    @Test fun mutedClipsExportSilent() {
        import()
        val loud = loudest(exportTo("loud.mp4"))
        assertTrue("unmuted export is silent: $loud", loud > 1000)
        tap("clip0"); tap("mute")
        tap("clip1"); tap("mute")
        val quiet = loudest(exportTo("muted.mp4"))
        assertTrue("muted export still has sound: $quiet", quiet < 100)
    }

    @Test fun exportedVideoMatchesTheEdit() {
        import()
        // red 3s + blue 3s  ->  blue at 2x (1.5s) then the first 1s of red
        scrub(1000); tap("trimEnd")
        tap("clip1"); tap("speed"); tap("speed2.0")
        // Hold the second clip and slide it in front of the first.
        tap("done")
        ui.onNodeWithTag("clip1").performTouchInput {
            down(center)
            advanceEventTime(900)
            repeat(10) { moveBy(Offset(-width / 10f, 0f)) }
            up()
        }
        ui.waitForIdle()
        assertTrue("clips did not swap", vm.timeline.clips.first().speed == 2f)
        near(2500, vm.timeline.durationMs)
        val copy = exportTo("export.mp4")
        shot("05-exported")

        val r = MediaMetadataRetriever().apply { setDataSource(copy.path) }
        near(2500, r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong(), 300)
        fun pixel(ms: Long): Int {
            val f = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
            return f.getPixel(f.width / 2, f.height / 2)
        }
        val first = pixel(700)
        val last = pixel(2100)
        assertTrue("start should be blue", Color.blue(first) > 180 && Color.red(first) < 80)
        assertTrue("end should be red", Color.red(last) > 180 && Color.blue(last) < 80)
        r.release()

        val tracks = MediaExtractor().apply { setDataSource(copy.path) }
        val kinds = (0 until tracks.trackCount).map { tracks.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!! }
        assertTrue("no sound track in $kinds", kinds.any { it.startsWith("audio/") })
        tracks.release()
    }

    // software-rules, on the running app.

    /** Presses something wherever it is, without scrolling to it. */
    private fun press(tag: String) {
        ui.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }

    private fun set(tag: String, value: Float) {
        ui.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        ui.waitForIdle()
    }

    private fun area(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun red(p: Int) = Color.red(p)
    private fun clipJson(id: Int, media: Int, more: String = "") =
        """{"id":$id,"uri":"media_$media","source":3000,"muted":true$more}"""

    @Test fun rule01_tracks() {
        openOutside(
            """{"clips":[${clipJson(1, 0)}],
                "layers":[{"id":2,"uri":"media_1","video":false,"start":0,"length":2000,"scale":1.0},
                          {"id":3,"uri":"media_2","video":true,"start":0,"length":1000,"scale":0.5,"from":1600}],
                "sounds":[{"id":4,"uri":"media_3","start":0,"length":2000},{"id":5,"uri":"media_3","start":500,"length":1500}],
                "titles":[{"id":6,"text":"one","start":0,"length":2000},{"id":7,"text":"two","start":500,"length":2000,"y":0.6}]}""",
            "red.mp4", "green.png", "twotone.mp4", "song.m4a",
        )
        shot("60-tracks")
        listOf("layer" to 2, "sound" to 2, "titleBar" to 2).forEach { (tag, n) ->
            val boxes = (0 until n).map { area("$tag$it") }
            assertTrue("$tag rows overlap: $boxes", !boxes[0].overlaps(boxes[1]))
        }
        tap("export")
        val movie = Movie(exportTo("tracks.mp4"))
        // The second overlay is on top and starts part-way into its file, in the blue part.
        isColour(movie.at(300), false, false, true)
        assertTrue(Color.green(movie.at(1500)) > 150)
    }

    @Test fun rule02_dragTrimSnap() {
        openOutside(
            """{"clips":[${clipJson(1, 0)}],"beats":[2000],
                "sounds":[{"id":2,"uri":"media_1","start":0,"length":1000}]}""",
            "red.mp4", "song.m4a",
        )
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("wave", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val perMs = area("sound0").width / 1000f
        ui.onNodeWithTag("sound0").performTouchInput {
            down(center); moveBy(Offset(900 * perMs, 0f)); up()
        }
        ui.waitForIdle()
        assertEquals("the end snaps to the beat, block ${area("sound0")}", 1000L, vm.timeline.sounds.single().startMs)
        press("sound0"); press("done")
        shot("61-chosen-sound")
        ui.onNodeWithTag("sound0-right", useUnmergedTree = true).performTouchInput {
            down(center); moveBy(Offset(500 * perMs, 0f)); up()
        }
        ui.waitForIdle()
        near(1500, vm.timeline.sounds.single().durationMs)
        ui.onNodeWithTag("sound0-left", useUnmergedTree = true).performTouchInput {
            down(center); moveBy(Offset(400 * perMs, 0f)); up()
        }
        ui.waitForIdle()
        near(1400, vm.timeline.sounds.single().startMs)
        near(400, vm.timeline.sounds.single().fromMs)
    }

    @Test fun rule04_duck() {
        openOutside(
            """{"clips":[{"id":1,"uri":"media_0","source":3000,"volume":0.0,"voice":true}],
                "sounds":[{"id":2,"uri":"media_1","start":0,"length":2000,"duck":0.2}]}""",
            "twotone.mp4", "song.m4a",
        )
        tap("export")
        val file = exportTo("duck.mp4")
        val under = loudness(file, 300, 1300)
        val after = loudness(file, 1900, 2000)
        assertTrue("ducked $under, after $after", under < after * 0.45 && under > 0)
    }

    @Test fun rule05_toneAndLibrary() {
        openOutside(
            """{"clips":[${clipJson(1, 0)}],
                "sounds":[{"id":2,"uri":"media_1","start":0,"length":1000},
                          {"id":3,"uri":"media_1","start":1200,"length":1000,"mid":-12}]}""",
            "red.mp4", "song.m4a",
        )
        tap("export")
        val file = exportTo("tone.mp4")
        val plain = loudness(file, 200, 900)
        val cut = loudness(file, 1400, 2100)
        assertTrue("plain $plain, cut $cut", cut < plain * 0.6 && cut > 0)
        press("sound0")
        val before = vm.library.size
        press("librarySave")
        assertEquals(before + 1, vm.library.size)
        press("library0")
        assertEquals(3, vm.timeline.sounds.size)
    }

    @Test fun rule06_hits() {
        openOutside(
            """{"clips":[${clipJson(1, 0, """,
                "hits":[{"kind":"zoomblur","at":500,"length":500},{"kind":"motionblur","at":1100,"length":500},
                        {"kind":"glitch","at":1700,"length":500},{"kind":"whip","at":2300,"length":500}]""")}]}""",
            "box.mp4",
        )
        tap("export")
        val movie = Movie(exportTo("hits.mp4"))
        val grey = { r: Int, g: Int, b: Int -> r in 40..200 && g in 40..200 && b in 40..200 }
        val split = { r: Int, _: Int, b: Int -> kotlin.math.abs(r - b) > 90 }
        val plain = count(movie.frame(200), grey)
        assertTrue("zoom blur", count(movie.frame(510), grey) > plain + 1000)
        assertTrue("motion blur", count(movie.frame(1110), grey) > plain + 1000)
        assertTrue("glitch split", count(movie.frame(1710), split) > count(movie.frame(200), split) + 500)
        assertTrue("whip", count(movie.frame(2310), grey) > plain + 1000)
        assertTrue("died away", count(movie.frame(2900), grey) < plain + 1000)
    }

    @Test fun rule07_transitions() {
        // Every kind leaves some of the old picture half-way and shows it all at the start.
        val old = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        TRANSITIONS.map { it.first }.filter { it !in listOf("none", "black", "white") }.forEach { kind ->
            val half = transitionPicture(Transition(kind, 0.5f, 0), old)
            val left = count(half) { r, _, _ -> r > 100 }
            val opacity = Transition(kind, 0.5f, 0).opacity
            assertTrue("$kind keeps $left at $opacity", left > 500 && (left < 160 * 90 || opacity < 1f))
        }
        openOutside(
            """{"clips":[${clipJson(1, 0)},${clipJson(2, 1, ""","transition":"circle","transitionMs":1000""")}]}""",
            "red.mp4", "blue.mp4",
        )
        tap("export")
        val movie = Movie(exportTo("circle.mp4"))
        isColour(movie.at(3450), false, false, true)
        isColour(movie.at(3450, 0.03f, 0.05f), true, false, false)
        isColour(movie.at(4300, 0.03f, 0.05f), false, false, true)
    }

    @Test fun rule08_curve() {
        openOutside(
            """{"clips":[${clipJson(1, 0, ""","curvePoints":[[0,1],[0.5,4],[1,1]]""")}]}""",
            "red.mp4",
        )
        val length = vm.timeline.durationMs
        assertTrue("length $length", length in 1200..2000)
        tap("export")
        near(length, Movie(exportTo("curve.mp4")).durationMs, 250)
        press("clip0")
        tap("speed")
        ui.onNodeWithTag("curvePad").performTouchInput { down(Offset(width * 0.25f, height * 0.9f)); up() }
        ui.waitForIdle()
        shot("62-curve-pad")
        assertEquals(4, vm.timeline.clips.single().curvePoints.size)
        press("dropPoint0")
        assertEquals(3, vm.timeline.clips.single().curvePoints.size)
    }

    @Test fun rule09_cropOverTime() {
        openOutside(
            """{"clips":[${clipJson(1, 0, ""","keys":[{"at":500},{"at":2000,"cropLeft":0.4}]""")}]}""",
            "red.mp4",
        )
        tap("export")
        val movie = Movie(exportTo("keyed-crop.mp4"))
        isColour(movie.at(200, 0.1f, 0.5f), true, false, false)
        isColour(movie.at(2500, 0.1f, 0.5f), false, false, false)
        isColour(movie.at(2500, 0.7f, 0.5f), true, false, false)
    }

    @Test fun rule10_colour() {
        openOutside(
            """{"clips":[${clipJson(1, 0, ""","look":{"curve":[1,0.75,0.5,0.25,0]}""")},
                ${clipJson(2, 0, ""","look":{"exposure":-1}""")},
                ${clipJson(3, 0, ""","look":{"shadows":1,"temperature":-1}""")},
                ${clipJson(4, 0, ""","look":{"highlights":-1,"tint":0.5,"highColor":"#6878B8"}""")}]}""",
            "halves.mp4",
        )
        // The preview goes through the same shader: white on the left shows dark.
        ui.waitUntil(15_000) { exists("graded") }
        assertTrue("preview", red(onScreen(0.25f, 0.5f)) < 90)
        shot("63-inverted")
        tap("export")
        val movie = Movie(exportTo("colour.mp4"))
        isColour(movie.at(500, 0.25f, 0.5f), false, false, false)
        isColour(movie.at(500, 0.75f, 0.5f), true, true, true)
        val dim = movie.at(3500, 0.25f, 0.5f)
        assertTrue("exposure ${red(dim)}", red(dim) in 60..130)
        val lifted = movie.at(6500, 0.75f, 0.5f)
        assertTrue("shadows ${red(lifted)}", red(lifted) > 45)
        val cool = movie.at(6500, 0.25f, 0.5f)
        assertTrue("temperature", Color.blue(cool) > red(cool) + 40)
        val tinted = movie.at(9500, 0.25f, 0.5f)
        assertTrue("wheel and tint", Color.blue(tinted) > Color.green(tinted) + 30 && red(tinted) < 200)
    }

    @Test fun rule11_texture() {
        openOutside(
            """{"clips":[${clipJson(1, 0, ""","look":{"vignette":1}""")},
                ${clipJson(2, 0, ""","look":{"grain":1}""")},
                ${clipJson(3, 1, ""","look":{"glow":1}""")},
                ${clipJson(4, 2)},
                ${clipJson(5, 2, ""","look":{"sharpen":1}""")}]}""",
            "red.mp4", "box.mp4", "busy60.mp4",
        )
        tap("export")
        val movie = Movie(exportTo("texture.mp4"))
        assertTrue(red(movie.at(500, 0.02f, 0.03f)) < 120)
        assertTrue(red(movie.at(500)) > 170)
        val grain = movie.frame(3500)
        val values = (0 until 200).map { red(grain.getPixel(100 + it, grain.height / 2)) }
        assertTrue("grain ${values.min()}..${values.max()}", values.max() - values.min() > 14)
        // Just outside the white box.
        val halo = movie.at(6500, 0.24f, 0.5f)
        assertTrue("glow ${red(halo)}", red(halo) > 25)
        fun detail(frame: Bitmap): Long {
            var sum = 0L
            for (y in 0 until frame.height step 4) for (x in 0 until frame.width - 1) {
                sum += kotlin.math.abs(red(frame.getPixel(x, y)) - red(frame.getPixel(x + 1, y)))
            }
            return sum
        }
        val soft = detail(movie.frame(10_500))
        val sharp = detail(movie.frame(13_500))
        assertTrue("sharpen $soft then $sharp", sharp > soft * 11 / 10)
    }

    @Test fun rule12_adjustment() {
        openOutside(
            """{"clips":[${clipJson(1, 0)},${clipJson(2, 1)}],
                "adjustments":[{"id":3,"start":2000,"length":2000,"look":{"exposure":-1}}],
                "titles":[{"id":4,"text":"MMMM","start":0,"length":6000,"size":0.2}]}""",
            "red.mp4", "blue.mp4",
        )
        shot("64-adjustment-bar")
        assertTrue(exists("adjustBar0"))
        tap("export")
        val movie = Movie(exportTo("adjust.mp4"))
        assertTrue(red(movie.at(1000, 0.05f, 0.1f)) > 170)
        assertTrue("red under it", red(movie.at(2500, 0.05f, 0.1f)) < 140)
        assertTrue("blue under it", Color.blue(movie.at(3500, 0.05f, 0.1f)) < 140)
        assertTrue(Color.blue(movie.at(4500, 0.05f, 0.1f)) > 170)
        assertTrue("text untouched", count(movie.frame(2500), white) > 500)
    }

    @Test fun rule13_mask() {
        openOutside(
            """{"clips":[${clipJson(1, 0, ""","look":{"exposure":-1},
                "mask":{"points":[[0,0],[0.4,0],[0.4,1],[0,1]],"feather":0,
                        "keys":[{"at":500},{"at":1500,"dx":0.6}]}""")}]}""",
            "red.mp4",
        )
        tap("export")
        val movie = Movie(exportTo("mask.mp4"))
        assertTrue(red(movie.at(200, 0.2f, 0.5f)) < 140)
        assertTrue(red(movie.at(200, 0.8f, 0.5f)) > 170)
        assertTrue("moved", red(movie.at(2500, 0.2f, 0.5f)) > 170)
        assertTrue("moved", red(movie.at(2500, 0.8f, 0.5f)) < 140)
        press("clip0")
        tap("mask")
        press("maskRemove")
        ui.onNodeWithTag("maskPad").performTouchInput {
            down(Offset(width * 0.2f, height * 0.2f))
            moveTo(Offset(width * 0.8f, height * 0.2f))
            moveTo(Offset(width * 0.5f, height * 0.8f))
            up()
        }
        ui.waitForIdle()
        shot("65-drawn-mask")
        assertEquals(3, vm.timeline.clips.single().mask!!.points.size)
    }

    @Test fun rule14_presets() {
        openOutside(
            """{"presets":{"dim":{"exposure":-1}},"clips":[${clipJson(1, 0, ""","look":"dim"""")},${clipJson(2, 0)}]}""",
            "red.mp4",
        )
        assertEquals(-1f, vm.timeline.clips[0].look.exposure)
        press("clip0")
        tap("look")
        ui.onNodeWithTag("presetName").performTextInput("mine")
        closeSoftKeyboard()
        press("presetSave")
        shot("66-look-panel")
        press("done")
        press("clip1")
        tap("look")
        assertEquals(0f, vm.timeline.clips[1].look.exposure)
        press("preset${vm.presets.keys.indexOf("mine")}")
        assertEquals(-1f, vm.timeline.clips[1].look.exposure)
    }

    @Test fun rule15_longText() {
        import()
        val long = "a long line of words ".repeat(20) + "\nand a second\nand a third\nand a fourth"
        tap("words")
        ui.onNodeWithTag("words").performTextInput(long)
        closeSoftKeyboard()
        press("setText")
        assertTrue(vm.timeline.clips.any { it.text == long })
        press("textFree")
        ui.onNodeWithTag("titleText").performTextInput(long)
        closeSoftKeyboard()
        press("titleAdd")
        assertEquals(long, vm.timeline.titles.single().text)
        assertTrue(titleBitmap(vm.timeline.titles.single(), 720, 1280).width <= 1280)
        assertTrue(titleBitmap(Title(1, "m".repeat(400), 0, 1000), 720, 405).width <= 405)
    }

    @Test fun rule17_projectFile() {
        openOutside(
            """{"presets":{"p":{"grain":0.2}},"clips":[${clipJson(1, 0, ""","voice":true,"bass":3,"reverb":0.2,
                "curvePoints":[[0,1],[1,2]],"look":{"glow":0.3,"shadowColor":"#6878B8"},
                "mask":{"points":[[0,0],[1,0],[1,1]],"invert":true},"keys":[{"at":0,"cropTop":0.1}]""")}],
                "adjustments":[{"id":2,"start":0,"length":1000,"look":"p","track":2}],
                "sounds":[{"id":3,"uri":"media_1","start":0,"length":1000,"duck":0.3,"voice":true,"treble":-2,"track":2}],
                "layers":[{"id":4,"uri":"media_0","video":true,"start":0,"length":1000,"from":500,"track":3}],
                "titles":[{"id":5,"text":"x","start":0,"length":1000,"track":2}]}""",
            "red.mp4", "song.m4a",
        )
        val opened = vm.timeline
        assertEquals(0.2f, opened.adjustments.single().look.grain)
        assertEquals(0.3f, opened.sounds.single().duck)
        assertEquals(500L, opened.layers.single().fromMs)
        assertTrue(opened.clips.single().mask!!.invert)
        assertEquals(opened, Drafts.list(app).first().timeline)
    }
}
