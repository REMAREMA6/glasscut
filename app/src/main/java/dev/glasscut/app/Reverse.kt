@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

private const val RATE = 30
private const val LONG_SIDE = 1280

private class Parts(val frames: List<File>, val sound: File?, val width: Int, val height: Int)

/** Makes a new video that plays the used part of [clip] backwards. Call on the main thread. */
fun reverseClip(context: Context, clip: Clip, onDone: (Result<Uri>) -> Unit) {
    val work = File(context.cacheDir, "reverse_${System.nanoTime()}").apply { mkdirs() }
    val main = Handler(Looper.getMainLooper())
    val finish = { result: Result<Uri> ->
        work.deleteRecursively()
        onDone(result)
    }
    thread {
        val parts = runCatching { takeApart(context, clip, work) }
        main.post {
            parts.fold(
                { runCatching { join(context, it, finish) }.onFailure { e -> finish(Result.failure(e)) } },
                { finish(Result.failure(it)) },
            )
        }
    }
}

/** Writes the clip's pictures, last first, and its sound turned around. */
private fun takeApart(context: Context, clip: Clip, work: File): Parts {
    val count = ((clip.endMs - clip.startMs) * RATE / 1000).toInt().coerceAtLeast(1)
    var width = 0
    var height = 0
    val reader = MediaMetadataRetriever()
    val frames = try {
        reader.setDataSource(context, Uri.parse(clip.uri))
        List(count) { i ->
            // The middle of each frame's slot, counting down from the end.
            val at = clip.startMs * 1000 + (count - 1 - i) * 1_000_000L / RATE + 500_000L / RATE
            var frame = requireNotNull(reader.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST))
            val scale = LONG_SIDE.toFloat() / maxOf(frame.width, frame.height)
            if (scale < 1f) {
                frame = Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt(), (frame.height * scale).toInt(), true)
            }
            width = frame.width / 2 * 2
            height = frame.height / 2 * 2
            File(work, "$i.jpg").also { file ->
                file.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            }
        }
    } finally {
        reader.release()
    }
    return Parts(frames, reverseSound(context, clip, File(work, "sound.wav")), width, height)
}

private fun reverseSound(context: Context, clip: Clip, out: File): File? {
    var rate = 0
    var channels = 0
    var kept = ShortArray(0)
    var size = 0
    val found = decodeSound(context, clip.uri) { samples, r, c, startUs ->
        rate = r
        channels = c
        var n = 0
        while (samples.hasRemaining()) {
            val us = startUs + (n / c) * 1_000_000L / r
            val sample = samples.get()
            if (us >= clip.startMs * 1000 && us < clip.endMs * 1000) {
                if (size == kept.size) kept = kept.copyOf(maxOf(8192, size * 2))
                kept[size++] = sample
            }
            n++
        }
    }
    if (!found || size == 0) return null
    val bytes = ByteBuffer.allocate(44 + size * 2).order(ByteOrder.LITTLE_ENDIAN)
    bytes.put("RIFF".toByteArray()).putInt(36 + size * 2).put("WAVEfmt ".toByteArray())
    bytes.putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate)
    bytes.putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
    bytes.put("data".toByteArray()).putInt(size * 2)
    // Whole moments are reordered, so left stays left and right stays right.
    for (moment in size / channels - 1 downTo 0) {
        for (c in 0 until channels) bytes.putShort(kept[moment * channels + c])
    }
    out.writeBytes(bytes.array())
    return out
}

private fun join(context: Context, parts: Parts, onDone: (Result<Uri>) -> Unit) {
    val size = Presentation.createForWidthAndHeight(parts.width, parts.height, Presentation.LAYOUT_SCALE_TO_FIT)
    val pictures = parts.frames.map { file ->
        val item = MediaItem.Builder().setUri(Uri.fromFile(file)).setImageDurationMs(1000L / RATE).build()
        EditedMediaItem.Builder(item)
            .setDurationUs(1_000_000L / RATE)
            .setFrameRate(RATE)
            .setEffects(Effects(emptyList(), listOf(size)))
            .build()
    }
    val sequences = mutableListOf(EditedMediaItemSequence(pictures))
    parts.sound?.let {
        val sound = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(it))).build()
        sequences += EditedMediaItemSequence(listOf(sound))
    }
    val out = File(context.filesDir, "reversed_${System.nanoTime()}.mp4")
    Transformer.Builder(context)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) =
                onDone(Result.success(Uri.fromFile(out)))

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException,
            ) {
                out.delete()
                onDone(Result.failure(exportException))
            }
        })
        .build()
        .start(Composition.Builder(sequences).build(), out.absolutePath)
}
