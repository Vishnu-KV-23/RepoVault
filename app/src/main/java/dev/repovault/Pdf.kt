package dev.repovault

import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import kotlin.math.*

class PdfModel(file: File, memory: Int) : ViewModel() {
    private val mutex = Mutex()
    private var renderer: PdfRenderer? = null
    val count = MutableStateFlow<Int?>(null)
    private val budget = (memory / 5).coerceIn(8, 64) * 1024 * 1024
    private val cache = object : LruCache<Pair<Int, Int>, Bitmap>(budget) {
        override fun sizeOf(key: Pair<Int, Int>, value: Bitmap) = value.allocationByteCount
    }
    init {
        viewModelScope.launch(Dispatchers.IO) {
            mutex.withLock {
                count.value = runCatching {
                    val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    try { PdfRenderer(descriptor).also { renderer = it }.pageCount }
                    catch (e: Exception) { descriptor.close(); throw e }
                }.getOrDefault(0)
            }
        }
    }

    suspend fun render(index: Int, width: Int): Bitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val key = index to width
            cache.get(key) ?: try {
                renderer?.openPage(index)?.use { page ->
                    val ratio = page.height.toDouble() / page.width
                    val w = minOf(2 * width, sqrt(budget / 12.0 / ratio).toInt(), 8192, (8192 / ratio).toInt()).coerceAtLeast(1)
                    val h = (w * ratio).roundToInt().coerceIn(1, 8192)
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    cache.put(key, bitmap)
                    bitmap
                }
            } catch (_: OutOfMemoryError) { cache.evictAll(); null }
            catch (_: Exception) { null }
        }
    }

    override fun onCleared() {
        CoroutineScope(Dispatchers.IO).launch {
            mutex.withLock { cache.evictAll(); renderer?.close(); renderer = null }
        }
    }
}

@Composable
fun PdfView(reader: ReaderModel) {
    val ctx = LocalContext.current
    val pdf = viewModel { PdfModel(reader.state.value.doc!!.file, ctx.getSystemService(ActivityManager::class.java).memoryClass) }
    val pages = pdf.count.collectAsState().value ?: return Loading()
    if (pages == 0) return Notice("Cannot open PDF", "The document may be encrypted, empty or damaged.")
    val list = rememberLazyListState()
    val pageNumber by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }
    var scale by rememberSaveable { mutableFloatStateOf(1f) }
    var x by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
        val width = constraints.maxWidth
        val pageWidth = maxWidth * scale
        LazyColumn(Modifier.fillMaxSize().pointerInput(width) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pan = event.calculatePan()
                    val pinch = event.changes.count { it.pressed } >= 2
                    if (pinch || (scale > 1f && abs(pan.x) > abs(pan.y))) {
                        val next = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                        val focus = event.calculateCentroid()
                        val factor = next / scale
                        val limit = width * (next - 1) / 2
                        val center = focus.x - width / 2
                        x = ((x - center) * factor + center + pan.x).coerceIn(-limit, limit)
                        if (pinch) list.dispatchRawDelta((list.firstVisibleItemScrollOffset + focus.y) * (factor - 1) - pan.y)
                        scale = next
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }, state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages) { index ->
                var failed by remember(width) { mutableStateOf(false) }
                val page by produceState<Bitmap?>(null, index, width) {
                    value = pdf.render(index, width)
                    failed = value == null
                }
                val bitmap = page
                if (bitmap != null) {
                    Image(bitmap.asImageBitmap(), "Page ${index + 1}",
                        Modifier.offset { IntOffset(x.roundToInt(), 0) }.requiredWidth(pageWidth)
                            .height(pageWidth * (bitmap.height.toFloat() / bitmap.width)),
                        contentScale = ContentScale.Fit)
                } else Box(Modifier.fillMaxWidth().height(pageWidth * 1.4f), contentAlignment = Alignment.Center) {
                    if (failed) Text("Cannot render page ${index + 1}") else CircularProgressIndicator()
                }
            }
        }
        Surface(Modifier.align(Alignment.BottomCenter).padding(18.dp), shape = MaterialTheme.shapes.large, tonalElevation = 8.dp) {
            Text("$pageNumber / $pages", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
}
