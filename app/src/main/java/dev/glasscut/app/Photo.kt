package dev.glasscut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A photo no bigger than [longSide], so editing stays quick. */
fun loadPhoto(context: Context, uri: Uri, longSide: Int = 2048): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= longSide) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return requireNotNull(context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) })
}

/** The photo with the chosen turn, mirror, shape and colours. [look] carries them, as a clip does. */
fun editedPhoto(source: Bitmap, look: Clip, shape: String): Bitmap {
    val turn = Matrix().apply {
        postScale(if (look.flipped) -1f else 1f, 1f)
        postRotate(-look.rotation.toFloat())
    }
    val turned = Bitmap.createBitmap(source, 0, 0, source.width, source.height, turn, true)
    // A chosen shape is cut from the middle.
    val aspect = aspectOf(shape) ?: (turned.width.toFloat() / turned.height)
    val w = minOf(turned.width, (turned.height * aspect).toInt()).coerceAtLeast(1)
    val h = minOf(turned.height, (turned.width / aspect).toInt()).coerceAtLeast(1)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(colourOf(look)) }
    Canvas(out).drawBitmap(turned, (w - turned.width) / 2f, (h - turned.height) / 2f, paint)
    return out
}

val COLLAGES = listOf("side" to "Side by side", "stack" to "Stacked", "grid" to "Grid")

/** Where each of [count] photos goes on a square of side 1. */
fun collageCells(layout: String, count: Int): List<RectF> = List(count) { i ->
    val columns = when (layout) { "side" -> count; "stack" -> 1; else -> 2 }
    val rows = (count + columns - 1) / columns
    val row = i / columns
    // A last row that is not full shares the whole width.
    val inRow = if (row == rows - 1) count - row * columns else columns
    val column = i % columns
    RectF(column.toFloat() / inRow, row.toFloat() / rows, (column + 1f) / inRow, (row + 1f) / rows)
}

/** The photos on one square picture, each filling its cell. */
fun collage(photos: List<Bitmap>, layout: String, border: Boolean, side: Int = 2048): Bitmap {
    val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(Color.WHITE)
    val gap = if (border) side / 80f else 0f
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    collageCells(layout, photos.size).forEachIndexed { i, cell ->
        val to = RectF(cell.left * side + gap, cell.top * side + gap, cell.right * side - gap, cell.bottom * side - gap)
        val photo = photos[i]
        val scale = maxOf(to.width() / photo.width, to.height() / photo.height)
        val w = (to.width() / scale).toInt().coerceIn(1, photo.width)
        val h = (to.height() / scale).toInt().coerceIn(1, photo.height)
        val from = Rect((photo.width - w) / 2, (photo.height - h) / 2, (photo.width + w) / 2, (photo.height + h) / 2)
        canvas.drawBitmap(photo, from, to, paint)
    }
    return out
}

@Composable
private fun Screen(title: String, back: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(48.dp)) {
            IconButton(close, Modifier.align(Alignment.CenterStart).testTag(back)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
            }
            Text(title, Modifier.align(Alignment.Center), fontWeight = FontWeight.Bold)
        }
        content()
    }

@Composable
private fun Chips(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), content = content,
)

@Composable
private fun Pick(tag: String, label: String, selected: Boolean = false, onClick: () -> Unit) =
    FilterChip(selected, onClick, { Text(label) }, Modifier.testTag(tag))

@Composable
fun PhotoEditor(vm: EditorViewModel, photo: Uri, close: () -> Unit) {
    val context = LocalContext.current
    var look by remember { mutableStateOf(Clip(0, "", 0)) }
    var shape by remember { mutableStateOf("original") }
    val small by produceState<Bitmap?>(null, photo) {
        value = withContext(Dispatchers.IO) { runCatching { loadPhoto(context, photo, 720) }.getOrNull() }
    }
    Screen("Edit Photo", "photoBack", close) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            small?.let { Image(editedPhoto(it, look, shape).asImageBitmap(), null, Modifier.fillMaxSize().testTag("photo")) }
        }
        Column(Modifier.fillMaxWidth().glass(20).padding(10.dp)) {
        Chips {
            listOf("none" to "None", "mono" to "Mono", "warm" to "Warm", "cool" to "Cool", "invert" to "Invert")
                .forEach { (key, label) -> Pick("photo-$key", label, look.filter == key) { look = look.copy(filter = key) } }
        }
        Chips {
            Pick("photoRotate", "Rotate") { look = look.copy(rotation = (look.rotation + 270) % 360) }
            Pick("photoMirror", "Mirror", look.flipped) { look = look.copy(flipped = !look.flipped) }
            listOf("original" to "Original", "1:1" to "1:1", "9:16" to "9:16", "16:9" to "16:9")
                .forEach { (key, label) -> Pick("shape$key", label, shape == key) { shape = key } }
        }
        @Composable
        fun Level(tag: String, label: String, value: Float, change: (Float) -> Unit) =
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.width(70.dp), fontSize = 12.sp)
                Slider(
                    value, change,
                    Modifier.height(32.dp).testTag(tag).semantics { setProgress { change(it); true } },
                    valueRange = -0.8f..0.8f,
                )
            }
        Level("photoLight", "Light", look.brightness) { look = look.copy(brightness = it) }
        Level("photoContrast", "Contrast", look.contrast) { look = look.copy(contrast = it) }
        Level("photoColour", "Colour", look.saturation) { look = look.copy(saturation = it) }
        vm.message?.let { Text(it) }
        Button(
            { val chosen = look; val cut = shape; vm.savePhoto { editedPhoto(loadPhoto(context, photo), chosen, cut) } },
            Modifier.fillMaxWidth().testTag("photoSave"), enabled = small != null && !vm.busy,
        ) { Text("Save photo") }
        }
    }
}

@Composable
fun Collage(vm: EditorViewModel, photos: List<Uri>, close: () -> Unit) {
    val context = LocalContext.current
    var layout by remember { mutableStateOf("grid") }
    var border by remember { mutableStateOf(true) }
    val small by produceState(emptyList<Bitmap>(), photos) {
        value = withContext(Dispatchers.IO) { photos.mapNotNull { runCatching { loadPhoto(context, it, 512) }.getOrNull() } }
    }
    Screen("Collage", "collageBack", close) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            if (small.isNotEmpty()) {
                Image(collage(small, layout, border, 720).asImageBitmap(), null, Modifier.fillMaxSize().testTag("collagePicture"))
            }
        }
        Column(Modifier.fillMaxWidth().glass(20).padding(10.dp)) {
        Chips {
            COLLAGES.forEach { (key, label) -> Pick("layout-$key", label, layout == key) { layout = key } }
            Pick("border", "Border", border) { border = !border }
        }
        vm.message?.let { Text(it) }
        Button(
            {
                val chosen = layout
                val edged = border
                vm.savePhoto { collage(photos.map { loadPhoto(context, it, 1024) }, chosen, edged) }
            },
            Modifier.fillMaxWidth().testTag("collageSave"), enabled = small.size >= 2 && !vm.busy,
        ) { Text("Save collage") }
        }
    }
}
