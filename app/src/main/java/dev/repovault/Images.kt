package dev.repovault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import coil3.*
import coil3.compose.*
import coil3.gif.AnimatedImageDecoder
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*

fun imageLoader(context: Context) = ImageLoader.Builder(context).components {
    add(AnimatedImageDecoder.Factory())
    add(SvgDecoder.Factory())
}.build()

fun imageRequest(context: Context, source: Any?, limit: Int = 2048): ImageRequest {
    val maxSide = (kotlin.math.sqrt(Runtime.getRuntime().maxMemory() / 48.0).toInt()).coerceIn(512, limit)
    return ImageRequest.Builder(context).data(source).size(maxSide, maxSide).build()
}

// ICO can contain a mix of PNG and Windows DIB frames. Decode only the largest icon.
fun iconBitmap(file: File): Bitmap? = runCatching {
    RandomAccessFile(file, "r").use { input ->
        fun bytes(n: Int) = ByteArray(n).also { input.readFully(it) }
        fun buffer(n: Int) = ByteBuffer.wrap(bytes(n)).order(ByteOrder.LITTLE_ENDIAN)
        val header = buffer(6)
        require(header.int == 65536)
        val count = header.short.toInt()
        require(count in 1..1024)
        val entries = buffer(count * 16)
        fun dimension(i: Int) = (entries.get(i).toInt() and 255).let { if (it == 0) 256 else it }
        val i = (0 until count).map { it * 16 }.maxBy { dimension(it) * dimension(it + 1) * 64 + entries.getShort(it + 6) }
        val size = entries.getInt(i + 8)
        require(size in 40..2097152)
        input.seek(entries.getInt(i + 12).toLong())
        val frame = buffer(size)
        if (frame.get(0) == 0x89.toByte()) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(frame.array(), 0, size, opts)
            require(opts.outWidth in 1..256 && opts.outHeight in 1..256)
            return@use BitmapFactory.decodeByteArray(frame.array(), 0, size)
        }
        val w = dimension(i)
        val h = dimension(i + 1)
        val bits = frame.getShort(14).toInt()
        require(bits in listOf(1, 4, 8, 24, 32) && frame.getInt(16) == 0)
        val palette = frame.getInt(0)
        val pixels = palette + if (bits <= 8) 4 * (1 shl bits) else 0
        val stride = ((w * bits + 31) / 32) * 4
        val mask = pixels + h * stride
        fun packed(base: Int, x: Int, b: Int) =
            (frame.get(base + x * b / 8).toInt() ushr (8 - b - x * b % 8)) and ((1 shl b) - 1)
        val colors = IntArray(w * h) { index ->
            val x = index % w
            val row = pixels + (h - 1 - index / w) * stride
            when (bits) {
                32 -> frame.getInt(row + x * 4)
                24 -> (0..2).sumOf { (frame.get(row + x * 3 + it).toInt() and 255) shl (8 * it) }
                else -> frame.getInt(palette + packed(row, x, bits) * 4) and 0xffffff
            }
        }
        if (bits != 32 || colors.none { it ushr 24 != 0 }) colors.indices.forEach { k ->
            val pos = mask + (h - 1 - k / w) * ((w + 31) / 32) * 4
            if (pos + k % w / 8 >= size || packed(pos, k % w, 1) == 0) colors[k] = colors[k] or (255 shl 24)
        }
        Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
    }
}.getOrNull()

@Composable
fun ImageView(doc: Document) {
    val ctx = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    fun zoom(factor: Float, pan: Offset, center: Offset) {
        val next = (scale * factor).coerceIn(1f, 8f)
        val focus = center - Offset(bounds.width / 2f, bounds.height / 2f)
        val moved = (offset - focus) * (next / scale) + focus + pan
        val x = bounds.width * (next - 1) / 2
        val y = bounds.height * (next - 1) / 2
        offset = Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y))
        scale = next
    }
    val model by produceState<Any?>(null, doc.file) {
        value = withContext(Dispatchers.IO) {
            if (doc.file.extension.equals("ico", true)) iconBitmap(doc.file) ?: doc.file else doc.file
        }
    }
    val request = remember(model) { imageRequest(ctx, model) }
    val painter = rememberAsyncImagePainter(request)
    val state by painter.state.collectAsState()
    Box(Modifier.fillMaxSize().clipToBounds().background(Color.Black).onSizeChanged { bounds = it }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom(if (scale > 1f) 1f / scale else 2.5f, Offset.Zero, it) }) }
        .pointerInput(Unit) { detectTransformGestures { center, pan, z, _ -> zoom(z, pan, center) } },
        contentAlignment = Alignment.Center) {
        Image(painter, doc.file.name, Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
        }, contentScale = ContentScale.Fit)
        when {
            model == null || state is AsyncImagePainter.State.Loading -> CircularProgressIndicator()
            state is AsyncImagePainter.State.Error -> Text("Cannot decode this image")
        }
    }
}
