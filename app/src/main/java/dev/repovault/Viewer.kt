@file:OptIn(ExperimentalMaterial3Api::class)
package dev.repovault

import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val LIMIT = 2 * 1024 * 1024
fun mime(file: File, kind: FileKind): String = when (file.extension.lowercase()) {
    "md", "markdown", "mdx" -> "text/markdown"
    "svg" -> "image/svg+xml"
    "ico" -> "image/x-icon"
    else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
        ?: if (kind == FileKind.Text) "text/plain" else "application/octet-stream"
}

class TextPreview(val content: String) {
    private val offsets: IntArray
    val count get() = offsets.size - 1
    init {
        offsets = IntArray(content.count { it == '\n' } + 2)
        var row = 1
        content.forEachIndexed { index, c -> if (c == '\n') offsets[row++] = index + 1 }
        offsets[row] = content.length + 1
    }
    fun line(i: Int) = content.substring(offsets[i], offsets[i + 1] - 1).removeSuffix("\r")
}

data class Document(val file: File, val kind: FileKind, val length: Long, val type: String, val text: TextPreview?)
data class ViewState(val doc: Document? = null, val error: Boolean = false)

class ReaderModel(val root: File, private val path: File) : ViewModel() {
    val state = MutableStateFlow(ViewState())
    val article = MutableStateFlow<Article?>(null)
    init {
        viewModelScope.launch(Dispatchers.IO) {
            state.value = runCatching {
                require(isRepository(root))
                val file = inside(root, path)
                require(file.isFile && file.canRead())
                val kind = classify(file)
                val length = file.length()
                val text = if (kind == FileKind.Text || kind == FileKind.Markdown) {
                    file.inputStream().use { stream ->
                        val data = ByteArray(minOf(length, LIMIT.toLong()).toInt())
                        var n = 0
                        while (n < data.size) {
                            val r = stream.read(data, n, data.size - n)
                            if (r < 1) break
                            n += r
                        }
                        TextPreview(String(data, 0, n, Charsets.UTF_8).removePrefix("\uFEFF"))
                    }
                } else null
                ViewState(Document(file, kind, length, mime(file, kind), text))
            }.getOrElse { ViewState(error = true) }
            state.value.doc?.takeIf { it.kind == FileKind.Markdown }?.let {
                article.value = withContext(Dispatchers.Default) { article(it.text!!.content) }
            }
        }
    }
}

@Composable
fun Viewer(root: File, file: File, anchor: String?, defaultWrap: Boolean, back: () -> Unit, follow: (LocalLink, Boolean) -> Unit) {
    val reader = viewModel { ReaderModel(root, file) }
    val state by reader.state.collectAsStateWithLifecycle()
    val doc = state.doc
    val share = shareAction(root, file)
    var raw by rememberSaveable { mutableStateOf(false) }
    var wrap by rememberSaveable { mutableStateOf(defaultWrap) }
    Scaffold(topBar = {
        TopAppBar(title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = {
                if (doc?.kind == FileKind.Markdown) TextButton({ raw = !raw }) { Text(if (raw) "Rendered" else "Raw") }
                if (doc?.kind == FileKind.Text || raw) IconToggleButton(wrap, { wrap = it }) {
                    Icon(Icons.AutoMirrored.Rounded.WrapText, "Word wrap")
                }
                IconButton(share, enabled = doc != null) { Icon(Icons.Rounded.Share, "Share file") }
            })
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (doc?.text != null && doc.length > LIMIT) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text("Large file • Showing the first 2 MiB", Modifier.padding(12.dp))
                }
            }
            when {
                state.error -> Notice("Cannot read file", "The file is missing or outside this repository.")
                doc == null -> Loading()
                doc.kind == FileKind.Text || raw -> SourceView(doc, wrap)
                doc.kind == FileKind.Image -> ImageView(doc)
                doc.kind == FileKind.Markdown -> MarkdownView(reader, doc, anchor, follow)
                doc.kind == FileKind.Pdf -> PdfView(reader)
                else -> Card(Modifier.fillMaxWidth().padding(20.dp)) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Binary file", style = MaterialTheme.typography.titleLarge)
                        Text(doc.file.name)
                        Text(doc.type)
                        Text(Formatter.formatFileSize(LocalContext.current, doc.length))
                        Button(share) { Text("Share") }
                    }
                }
            }
        }
    }
}

private val syntax = Regex("""//.*|#.*|".*?"|\b(?:class|fun|return|if|else|val|var|def|import|from|public|private|let|const|function|true|false|null|new|for|while|struct|void|int|package|async|await|in|object|interface|export)\b|\b\d+\b""")
private val languages = setOf("kt","kts","java","js","ts","tsx","jsx","rs","go","py","sh","c","h","cpp","cs","json","yaml","yml")

private fun highlighted(line: String, enabled: Boolean) = buildAnnotatedString {
    append(line)
    if (enabled && line.length <= 4096) syntax.findAll(line).forEach {
        val color = when (it.value.first()) {
            '"', in '0'..'9' -> Color(0xFFFFCB83)
            '#', '/' -> Color(0xFF83A09A)
            else -> Color(0xFF71E0C3)
        }
        addStyle(SpanStyle(color), it.range.first, it.range.last + 1)
    }
}

@Composable
private fun SourceView(doc: Document, wrap: Boolean) {
    val text = doc.text!!
    val colored = doc.length <= 128 * 1024 && doc.file.extension.lowercase() in languages
    val horizontal = rememberScrollState()
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 21.sp)
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize().then(if (wrap) Modifier else Modifier.horizontalScroll(horizontal)),
            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 8.dp)) {
            items(text.count) { index ->
                Row {
                    androidx.compose.foundation.text.selection.DisableSelection {
                        Text((index + 1).toString().padStart(text.count.toString().length), style = style,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 16.dp))
                    }
                    val line = remember(index, text) { highlighted(text.line(index), colored) }
                    Text(line, style = style, softWrap = wrap)
                }
            }
        }
    }
}
