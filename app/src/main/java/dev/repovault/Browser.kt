package dev.repovault

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class Entry(val file: File, val directory: Boolean, val size: Long)
data class Listing(val entries: List<Entry>? = null, val error: Boolean = false)

class BrowserModel(val root: File, initial: File) : ViewModel() {
    private val _dir = MutableStateFlow(initial)
    val dir = _dir.asStateFlow()
    val listing = MutableStateFlow(Listing())
    var lastHidden = false
    private var job: Job? = null
    fun load(folder: File, hidden: Boolean) {
        job?.cancel()
        _dir.value = folder
        listing.value = Listing()
        job = viewModelScope.launch {
            listing.value = withContext(Dispatchers.IO) {
                runCatching {
                    require(isRepository(root))
                    val files = inside(root, folder).listFiles() ?: error("Unavailable")
                    Listing(files.mapNotNull {
                        if ((!hidden && it.name.startsWith('.')) || it.isLink()) return@mapNotNull null
                        val safe = inside(root, it)
                        Entry(safe, safe.isDirectory, safe.length())
                    }.sortedWith(compareByDescending<Entry> { it.directory }.thenBy { it.file.name.lowercase() }))
                }.getOrElse { Listing(error = true) }
            }
        }
    }
}

@Composable
fun Browser(root: File, initial: File, hidden: Boolean, leave: () -> Unit, open: (File) -> Unit) {
    val model = viewModel { BrowserModel(root, initial) }
    val listing by model.listing.collectAsStateWithLifecycle()
    val current by model.dir.collectAsStateWithLifecycle()
    LaunchedEffect(hidden) {
        if (model.listing.value.entries == null || model.lastHidden != hidden) {
            model.lastHidden = hidden
            model.load(current, hidden)
        }
    }
    fun back() { if (current == root) leave() else model.load(current.parentFile ?: root, hidden) }
    BackHandler(current != root) { back() }
    Page(root.name, ::back) {
        val path = generateSequence(current) { if (it != root) it.parentFile else null }.toList().reversed()
        val crumbs = rememberScrollState()
        LaunchedEffect(current, crumbs.maxValue) { crumbs.scrollTo(crumbs.maxValue) }
        Row(Modifier.horizontalScroll(crumbs).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            path.forEach { folder ->
                FilterChip(folder == current, { model.load(folder, hidden) }, label = { Text(folder.name) })
            }
        }
        when {
            listing.error -> Notice("Cannot open folder", "Check storage access or return to the parent folder.")
            listing.entries == null -> Loading()
            listing.entries!!.isEmpty() -> Notice("No visible files", "Hidden files can be enabled in Settings.")
            else -> key(current) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 60.dp)) {
                    items(listing.entries.orEmpty(), key = { it.file.path }) { entry ->
                        val file = entry.file
                        val icon = if (entry.directory) Icons.Rounded.Folder else when (extensionKind(file)) {
                            FileKind.Markdown -> Icons.AutoMirrored.Rounded.Article
                            FileKind.Pdf -> Icons.Rounded.PictureAsPdf
                            FileKind.Image -> Icons.Rounded.Image
                            else -> Icons.Rounded.Code
                        }
                        Row(Modifier.fillMaxWidth().clickable {
                            if (entry.directory) model.load(file, hidden) else open(file)
                        }.heightIn(min = 64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, if (entry.directory) "Folder" else "File", tint =
                                if (entry.directory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary)
                            Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (!entry.directory) Text(Formatter.formatShortFileSize(LocalContext.current, entry.size),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (entry.directory) Icon(Icons.Rounded.ChevronRight, null) else FileMenu(root, file)
                        }
                    }
                }
            }
        }
    }
}
