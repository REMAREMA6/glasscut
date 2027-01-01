package dev.glasscut.app

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.anyIntent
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

/** Taps every button on a real emulator and checks the exported file, not just the screen. */
@RunWith(AndroidJUnit4::class)
class EditorTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val vm get() = ui.activity.editor
    private val shots by lazy { File(app.getExternalFilesDir(null), "shots").apply { mkdirs() } }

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

    private fun tap(tag: String) {
        val node = ui.onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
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
        tap("moveRight")
        tap("moveLeft")
        tap("moveLeft")
        assertTrue(before != vm.timeline.clips.map { it.id })
        tap("add")
        ui.waitUntil(10_000) { vm.timeline.clips.size == 5 }
        shot("04-added")
    }

    @Test fun exportedVideoMatchesTheEdit() {
        import()
        // red 3s + blue 3s  ->  blue at 2x (1.5s) then the first 1s of red
        scrub(1000); tap("trimEnd")
        tap("clip1"); tap("speed"); tap("speed2.0")
        tap("moveLeft")
        near(2500, vm.timeline.durationMs)
        tap("export")
        ui.waitUntil(120_000) { !vm.exporting }
        shot("05-exported")
        val uri = requireNotNull(vm.lastExport) { "export failed: ${vm.message}" }
        val copy = File(app.getExternalFilesDir(null), "export.mp4")
        app.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }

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
}
