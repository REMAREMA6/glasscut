@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import java.io.File
import java.nio.ByteOrder
import kotlin.concurrent.thread

fun Clip.toMediaItem(): MediaItem = MediaItem.Builder()
    .setUri(Uri.parse(uri))
    .setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(startMs)
            .setEndPositionMs(endMs)
            .build()
    )
    .build()

/** Width and height as displayed, so portrait phone videos stay portrait. */
fun displaySize(context: Context, uri: String): Pair<Int, Int> {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(context, Uri.parse(uri))
        fun read(key: Int) = r.extractMetadata(key)?.toIntOrNull() ?: 0
        val w = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val h = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val turned = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
        if (w <= 0 || h <= 0) 1280 to 720 else if (turned) h to w else w to h
    } finally {
        r.release()
    }
}

private fun gain(level: Float): AudioProcessor = ChannelMixingAudioProcessor().apply {
    putChannelMixingMatrix(ChannelMixingMatrix(1, 1, floatArrayOf(level)))
    putChannelMixingMatrix(ChannelMixingMatrix(2, 2, floatArrayOf(level, 0f, 0f, level)))
}

/** Renders the timeline to an MP4. Must be called on the main thread. */
fun export(
    context: Context,
    timeline: Timeline,
    keep: (Context, File) -> Uri = ::saveToGallery,
    onDone: (Result<Uri>) -> Unit,
) {
    val heard = timeline.sounds.filter { it.startMs < timeline.durationMs }
    // Higher rows go on top.
    @Suppress("NAME_SHADOWING")
    val timeline = timeline.copy(layers = timeline.layers.sortedBy { it.track })
    val music = timeline.musicSound()
    if (heard.isEmpty() && music == null) return render(context, timeline, emptyList(), keep, onDone)
    thread {
        val placed = runCatching {
            val speech = if (heard.any { it.duck < 1f }) voiceSpans(context, timeline) else emptyList()
            heard.mapNotNull { placedSound(context, it, timeline.durationMs, speech = speech) } +
                listOfNotNull(music?.let { placedSound(context, it, timeline.durationMs, repeat = true) })
        }
        Handler(Looper.getMainLooper()).post {
            placed.fold({ render(context, timeline, it, keep, onDone) }, { onDone(Result.failure(it)) })
        }
    }
}

private fun render(
    context: Context,
    timeline: Timeline,
    sounds: List<Uri>,
    keep: (Context, File) -> Uri,
    onDone: (Result<Uri>) -> Unit,
) {
    val first = timeline.clips.first()
    var source = displaySize(context, first.uri)
    if (first.rotation % 180 != 0) source = source.second to source.first
    source = (source.first * (1f - first.cropLeft - first.cropRight)).toInt() to
        (source.second * (1f - first.cropTop - first.cropBottom)).toInt()
    val (width, height) = outputSize(source.first, source.second, timeline.ratio, timeline.resolution)
    val pictures = timeline.layers.associateWith { LayerPictures(context, it) }
    // A speed curve becomes several short items, each at one speed.
    val items = timeline.clips.flatMap { clip ->
        var offset = 0L
        clip.segments().map { segment ->
            val audio = mutableListOf<AudioProcessor>()
            val video = mutableListOf<Effect>()
            if (timeline.fps > 0) video += FrameDropEffect.createDefaultFrameDropEffect(timeline.fps.toFloat())
            if (segment.speed != 1f) video += SpeedChangeEffect(segment.speed)
            if (segment.speed != 1f || clip.pitch != 1f) {
                audio += SonicAudioProcessor().apply { setSpeed(segment.speed); setPitch(clip.pitch) }
            }
            if (clip.denoise) audio.add(0, DenoiseAudio())
            if (!clip.eq.isFlat) audio += ToneProcessor(clip.eq)
            val level = if (clip.muted) 0f else clip.volume
            if (level != 1f) audio += gain(level)
            if (clip.soundFade) audio += SoundFade(clip.durationMs, offset)
            if (clip.volumePoints.isNotEmpty() && !clip.muted) audio += VolumePoints(clip.volumePoints, offset)
            video += clip.lookEffects()
            if (clip.area != "none") video += Area(clip)
            if (clip.zoom) video += Zoom(clip.durationMs, offset)
            if (clip.effect in listOf("flash", "strobe", "bloom")) video += Flash(clip.effect, offset)
            if (clip.hits.any { it.kind == "flash" }) video += HitFlash(clip, offset)
            if (clip.keys.isNotEmpty() || clip.hits.isNotEmpty()) {
                video += ClipMove(clip, width.toFloat() / height, offset)
            }
            if (clip.effect !in listOf("none", "flash", "strobe")) {
                video += Move(clip.effect, width.toFloat() / height, offset)
            }
            val picture = backgroundUri(timeline.background)
            video += if (timeline.background == "black" || picture != null) {
                Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)
            } else {
                Backdrop(width, height, timeline.background)
            }
            if (picture != null) {
                var shape = displaySize(context, clip.uri)
                if (clip.rotation % 180 != 0) shape = shape.second to shape.first
                val aspect = shape.first * (1f - clip.cropLeft - clip.cropRight) /
                    (shape.second * (1f - clip.cropTop - clip.cropBottom))
                val around = surround(context, picture, width, height, aspect)
                video += OverlayEffect(ImmutableList.of<TextureOverlay>(BitmapOverlay.createStaticBitmapOverlay(around)))
            }
            val at = timeline.startOf(timeline.clips.indexOf(clip)) + offset
            val index = timeline.clips.indexOf(clip)
            val turns = clip.transition != "none" || (timeline.clips.getOrNull(index + 1)?.transition ?: "none") != "none"
            if (turns) {
                video += OverlayEffect(ImmutableList.of<TextureOverlay>(
                    TransitionOverlay(context, timeline, index, offset, width, height)
                ))
            }
            if (clip.isShaded) {
                val from = offset
                video += LookEffect(from) { clip.shadeAt(it) }
            }
            val seen = timeline.layers.filter {
                it.startMs < at + segment.durationMs && it.startMs + it.durationMs > at
            }
            // Layers go on in order; plain ones next to each other share a pass.
            val plain = mutableListOf<TextureOverlay>()
            fun flush() {
                if (plain.isNotEmpty()) video += OverlayEffect(ImmutableList.copyOf(plain))
                plain.clear()
            }
            seen.forEach {
                if (it.blend == "normal") plain += LayerOverlay(it, pictures.getValue(it), at, width)
                else {
                    flush()
                    video += Blend(it, pictures.getValue(it), at)
                }
            }
            flush()
            // Adjustment layers treat everything under them; text goes on afterwards.
            timeline.adjustments.filter { it.startMs < at + segment.durationMs && it.startMs + it.durationMs > at }
                .sortedBy { it.track }.forEach { a ->
                    video += LookEffect(at) { ms ->
                        if (a.visibleAt(ms)) Shade(a.look, a.mask, ms - a.startMs, seed = (ms / 33 % 97) / 97f + 0.013f)
                        else Shade(Look())
                    }
                }
            val titles = timeline.titles.filter {
                it.startMs < at + segment.durationMs && it.startMs + it.durationMs > at
            }
            if (titles.isNotEmpty()) {
                video += OverlayEffect(ImmutableList.copyOf(titles.map<Title, TextureOverlay> { TitleOverlay(it, at, height, width) }))
            }
            if (clip.text.isNotBlank()) video += textEffect(clip, height, width, offset)
            if (clip.fade) video += Fade(clip.durationMs, offset)
            offset += segment.durationMs
            val part = clip.copy(startMs = segment.startMs, endMs = segment.endMs)
            EditedMediaItem.Builder(part.toMediaItem()).setEffects(Effects(audio, video)).build()
        }
    }
    val sequences = mutableListOf(EditedMediaItemSequence(items))
    timeline.music?.takeIf { timeline.musicSound() == null }?.let {
        val song = EditedMediaItem.Builder(MediaItem.fromUri(it)).setRemoveVideo(true).build()
        sequences += EditedMediaItemSequence(listOf(song), true)
    }
    sounds.forEach {
        sequences += EditedMediaItemSequence(listOf(EditedMediaItem.Builder(MediaItem.fromUri(it)).build()))
    }
    val composition = Composition.Builder(sequences)
        .experimentalSetForceAudioTrack(true)
        .build()
    val out = File(context.cacheDir, "GlassCut_${System.currentTimeMillis()}.mp4")
    val builder = Transformer.Builder(context)
    if (timeline.bitrateMbps > 0f) {
        val settings = VideoEncoderSettings.Builder()
            .setBitrate((timeline.bitrateMbps * 1_000_000).toInt())
            .build()
        builder.setEncoderFactory(
            DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(settings).build()
        )
    }
    builder
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                onDone(runCatching { keep(context, out) })
            }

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
        .start(composition, out.absolutePath)
}

/** Writes the sound of one clip, as trimmed, to its own file. */
fun extractAudio(context: Context, clip: Clip, onDone: (Result<Uri>) -> Unit) {
    val edited = EditedMediaItem.Builder(clip.toMediaItem()).setRemoveVideo(true).build()
    val out = File(context.filesDir, "audio_${System.nanoTime()}.m4a")
    Transformer.Builder(context)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) =
                onDone(Result.success(Uri.fromFile(out)))

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException,
            ) = onDone(Result.failure(exportException))
        })
        .build()
        .start(edited, out.absolutePath)
}

/** Turns a still picture into a video clip, so photos and freeze frames edit like any clip. */
fun stillToVideo(context: Context, picture: Uri, durationMs: Long, onDone: (Result<Uri>) -> Unit) {
    val type = context.contentResolver.getType(picture)
    val item = MediaItem.Builder().setUri(picture).setMimeType(type).setImageDurationMs(durationMs).build()
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(picture).use { BitmapFactory.decodeStream(it, null, bounds) }
    val w = bounds.outWidth.coerceAtLeast(2)
    val h = bounds.outHeight.coerceAtLeast(2)
    val scale = minOf(1f, 1280f / maxOf(w, h))
    val size = Presentation.createForWidthAndHeight(
        (w * scale).toInt() / 2 * 2, (h * scale).toInt() / 2 * 2, Presentation.LAYOUT_SCALE_TO_FIT,
    )
    val edited = EditedMediaItem.Builder(item)
        .setDurationUs(durationMs * 1000)
        .setFrameRate(30)
        .setEffects(Effects(emptyList(), listOf(size)))
        .build()
    val out = File(context.filesDir, "still_${System.nanoTime()}.mp4")
    Transformer.Builder(context)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) =
                onDone(Result.success(Uri.fromFile(out)))

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException,
            ) = onDone(Result.failure(exportException))
        })
        .build()
        .start(edited, out.absolutePath)
}

private fun saveToGallery(context: Context, file: File): Uri {
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/GlassCut")
        }
    }
    val resolver = context.contentResolver
    val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values))
    resolver.openOutputStream(uri).use { output ->
        file.inputStream().use { it.copyTo(requireNotNull(output)) }
    }
    file.delete()
    return uri
}

/** Loudness of a sound file, one peak per [windowMs]. Slow: call off the main thread. */
fun soundLevels(context: Context, uri: String, windowMs: Long): List<Int> {
    val peaks = mutableListOf<Int>()
    var seen = 0L
    val found = decodeSound(context, uri) { samples, rate, channels, _ ->
        val slice = rate * windowMs / 1000 * channels
        while (samples.hasRemaining()) {
            if (seen % slice == 0L) peaks += 0
            peaks[peaks.lastIndex] = maxOf(peaks.last(), kotlin.math.abs(samples.get().toInt()))
            seen++
        }
    }
    require(found) { "No sound" }
    return peaks
}

/**
 * Hands the raw samples of [uri]'s sound to [take], a buffer at a time, with the sample rate, channel
 * count and the buffer's start time. False if there is no sound track. Call off the main thread.
 */
fun decodeSound(
    context: Context,
    uri: String,
    take: (java.nio.ShortBuffer, Int, Int, Long) -> Unit,
): Boolean {
    val source = MediaExtractor()
    source.setDataSource(context, Uri.parse(uri), null)
    val track = (0 until source.trackCount).firstOrNull {
        source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
    }
    if (track == null) {
        source.release()
        return false
    }
    val format = source.getTrackFormat(track)
    source.selectTrack(track)
    val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
    codec.configure(format, null, null, 0)
    codec.start()
    val info = MediaCodec.BufferInfo()
    var fed = false
    var done = false
    try {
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
                val out = codec.outputFormat
                take(
                    codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer(),
                    out.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                    out.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                    info.presentationTimeUs,
                )
                codec.releaseOutputBuffer(o, false)
                done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            }
        }
    } finally {
        codec.release()
        source.release()
    }
    return true
}

/** Saves the picture at [positionMs], with the clip's edits, as a JPEG in Pictures. */
fun saveCover(context: Context, timeline: Timeline, positionMs: Long, onDone: (Result<Uri>) -> Unit) {
    val i = timeline.indexAt(positionMs)
    val clip = timeline.clips[i]
    val at = clip.sourceAt(positionMs - timeline.startOf(i))
        .coerceIn(clip.startMs, (clip.endMs - Timeline.MIN_MS).coerceAtLeast(clip.startMs))
    // Render that one moment through the same pipeline as the video.
    val still = clip.copy(
        startMs = at, endMs = at + Timeline.MIN_MS, curve = emptyList(), speed = 1f,
        fade = false, soundFade = false, zoom = false, textFadeIn = false, transition = "none", effect = "none", area = "none", denoise = false,
    )
    export(context, timeline.copy(
        clips = listOf(still), music = null, sounds = emptyList(), fps = 0,
        // Layers keep the moment they had, moved so the still starts at zero.
        layers = timeline.layers.map { it.copy(startMs = it.startMs - positionMs) },
    ), ::saveFrame, onDone)
}

private fun saveFrame(context: Context, video: File): Uri {
    val r = MediaMetadataRetriever()
    val frame = try {
        r.setDataSource(video.path)
        requireNotNull(r.getFrameAtTime(0))
    } finally {
        r.release()
        video.delete()
    }
    return savePicture(context, frame)
}

/** Puts a picture in Pictures/GlassCut. */
fun savePicture(context: Context, frame: Bitmap): Uri {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "GlassCut_cover_${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/GlassCut")
        }
    }
    val resolver = context.contentResolver
    val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    resolver.openOutputStream(uri).use { frame.compress(Bitmap.CompressFormat.JPEG, 95, requireNotNull(it)) }
    return uri
}
