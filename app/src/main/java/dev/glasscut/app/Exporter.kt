@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.glasscut.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File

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
private fun displaySize(context: Context, uri: String): Pair<Int, Int> {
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

private fun silence(): AudioProcessor = ChannelMixingAudioProcessor().apply {
    putChannelMixingMatrix(ChannelMixingMatrix(1, 1, floatArrayOf(0f)))
    putChannelMixingMatrix(ChannelMixingMatrix(2, 2, floatArrayOf(0f, 0f, 0f, 0f)))
}

/** Renders the timeline to an MP4. Must be called on the main thread. */
fun export(context: Context, timeline: Timeline, onDone: (Result<Uri>) -> Unit) {
    val (width, height) = displaySize(context, timeline.clips.first().uri)
    val items = timeline.clips.map { clip ->
        val audio = mutableListOf<AudioProcessor>()
        val video = mutableListOf<Effect>()
        if (clip.speed != 1f) {
            audio += SonicAudioProcessor().apply { setSpeed(clip.speed) }
            video += SpeedChangeEffect(clip.speed)
        }
        if (clip.muted) audio += silence()
        video += Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)
        EditedMediaItem.Builder(clip.toMediaItem()).setEffects(Effects(audio, video)).build()
    }
    val composition = Composition.Builder(EditedMediaItemSequence(items))
        .experimentalSetForceAudioTrack(true)
        .build()
    val out = File(context.cacheDir, "GlassCut_${System.currentTimeMillis()}.mp4")
    Transformer.Builder(context)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                onDone(runCatching { saveToGallery(context, out) })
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
