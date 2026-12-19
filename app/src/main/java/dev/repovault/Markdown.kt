package dev.repovault

import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import coil3.compose.rememberAsyncImagePainter
import com.mikepenz.markdown.coil3.Coil3ImageTransformerImpl
import com.mikepenz.markdown.compose.MarkdownElement
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.*
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import com.mikepenz.markdown.model.*
import com.mikepenz.markdown.model.State as MdState
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.SyntaxThemes
import java.io.File
import java.net.URI
import kotlinx.coroutines.*

data class Illustration(val src: String, val width: Int?)
data class Fold(val title: String, val start: Int, val end: Int)
data class Article(val yaml: String?, val parsed: MdState, val pictures: Map<String, Illustration>,
                   val centers: List<IntRange>, val folds: List<Fold>, val headings: Map<String, Int>)

fun Article.containingFolds(index: Int): List<Int> {
    val nodeIndex = index - if (yaml == null) 0 else 1
    val pos = (parsed as? MdState.Success)?.node?.children?.getOrNull(nodeIndex)?.startOffset ?: return emptyList()
    return folds.filter { pos > it.start && pos < it.end }.map { it.start }
}

private fun slug(value: String) = value.lowercase().trim().replace(Regex("""[^\p{L}\p{N}_ -]"""), "").replace(' ', '-')

fun article(source: String): Article {
    val normalized = source.replace("\r\n", "\n")
    val yaml = Regex("""\A---[ \t]*\n([\s\S]*?)\n(?:---|\.\.\.)[ \t]*(?:\n|$)""").find(normalized)
    val pictures = mutableMapOf<String, Illustration>()
    val centers = mutableListOf<IntRange>()
    val folds = mutableListOf<Fold>()
    val stack = mutableListOf<Pair<String, Int>>()
    var centered: Int? = null
    val html = Regex("""(?is)<p\s+align\s*=\s*["']?center["']?\s*>|</p>|<img\b[^>]*>|<details[^>]*>\s*<summary[^>]*>.*?</summary>|</details>|<br\s*/?>|(?:\x60{3,}|~{3,})[^\n]*\n.*?(?:\n(?:\x60{3,}|~{3,})|\z)|\x60[^\n\x60]*\x60""")
    val body = normalized.drop(yaml?.value?.length ?: 0)
    val content = buildString {
        var from = 0
        for (match in html.findAll(body)) {
            append(body, from, match.range.first)
            from = match.range.last + 1
            val tag = match.value
            fun attribute(name: String) = Regex("""(?i)\b$name\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
                .find(tag)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
            when {
                tag.startsWith("<img", true) -> {
                    val key = "rv-image-" + pictures.size
                    pictures[key] = Illustration(attribute("src").orEmpty().replace("&amp;", "&"),
                        attribute("width")?.removeSuffix("px")?.toIntOrNull()?.coerceIn(1, 2048))
                    append("![" + attribute("alt").orEmpty().replace("]", "") + "](" + key + ")")
                }
                tag.startsWith("<p", true) -> { append("\n\n"); centered = length }
                tag.equals("</p>", true) -> { centered?.let { centers.add(it until length) }; centered = null; append("\n\n") }
                tag.startsWith("<details", true) -> {
                    append("\n\n")
                    val title = tag.replace(Regex("<[^>]+>"), "").trim().ifBlank { "Details" }
                    stack.add(title to length)
                    append("Details\n\n")
                }
                tag.equals("</details>", true) -> {
                    stack.removeLastOrNull()?.let { folds.add(Fold(it.first, it.second, length)) }
                    append("\n\n")
                }
                tag.startsWith("<br", true) -> append("  \n")
                else -> append(tag)
            }
        }
        append(body, from, body.length)
    }
    val parsed = parseMarkdown(content)
    val headings = mutableMapOf<String, Int>()
    if (parsed is MdState.Success) parsed.node.children.forEachIndexed { i, node ->
        if ("ATX_" in node.type.toString() || "SETEXT_" in node.type.toString()) {
            val label = content.substring(node.startOffset, node.endOffset).substringBefore('\n')
                .replace(Regex("""\[([^]]+)]\([^)]+\)"""), "$1").trim('#', ' ')
            val id = slug(label)
            var key = id
            var n = 1
            while (key in headings) key = id + "-" + n++
            headings[key] = i + if (yaml != null) 1 else 0
        }
    }
    return Article(yaml?.groupValues?.get(1), parsed, pictures, centers, folds, headings)
}

private class RepoImages(val root: File, val doc: File, val pictures: Map<String, Illustration>) :
    ImageTransformer by Coil3ImageTransformerImpl {
    @Composable
    override fun transform(link: String): ImageData? {
        val ctx = LocalContext.current
        val src = pictures[link]?.src ?: link
        val data by produceState<Any?>(null, src) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val uri = URI(src.replace(" ", "%20"))
                    if (uri.scheme.equals("https", true) && uri.host != null && uri.rawUserInfo == null) uri.toASCIIString()
                    else resolveLink(root, doc, src)?.file?.takeIf { it.isFile }
                }.getOrNull()
            }
        }
        val painter = rememberAsyncImagePainter(remember(data) { imageRequest(ctx, data, 1536) })
        return ImageData(painter)
    }

    override fun placeholderConfig(link: String, density: Density, containerSize: Size, imageWidth: ImageWidth,
                                   imageSize: Size, imageSizeChanged: ((String, Size) -> Unit)?): PlaceholderConfig {
        val normal = Coil3ImageTransformerImpl.placeholderConfig(link, density, containerSize, imageWidth, imageSize, imageSizeChanged)
        val size = normal.size
        if (size.width <= 0f || size.height <= 0f) return normal
        val src = pictures[link]?.src ?: link
        val requested = pictures[link]?.width?.toFloat()
            ?: if (src.startsWith("https://img.shields.io/", ignoreCase = true)) {
                // Coil rasterizes SVGs at the decode limit. Restore badge proportions at inline height.
                size.width * 22f / size.height
            } else return normal
        val width = minOf(requested, containerSize.width / density.density)
        return PlaceholderConfig(Size(width, width * size.height / size.width))
    }
}

@Composable
fun MarkdownView(reader: ReaderModel, doc: Document, anchor: String?, follow: (LocalLink, Boolean) -> Unit) {
    val article = reader.article.collectAsState().value ?: return Loading()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var applied by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(listOf<Int>()) }
    fun problem() = Toast.makeText(ctx, "Link unavailable in this repository", Toast.LENGTH_SHORT).show()
    fun jump(target: String) {
        val index = article.headings[target.lowercase()] ?: article.headings[slug(target)]
        if (index != null) {
            expanded = expanded.union(article.containingFolds(index)).toList()
            scope.launch { list.scrollToItem(index) }
        } else problem()
    }
    LaunchedEffect(anchor) { if (!applied && anchor != null) { applied = true; jump(anchor) } }
    val handler = object : UriHandler {
        override fun openUri(uri: String) {
            val url = Uri.parse(uri)
            if (url.scheme?.lowercase() in setOf("http", "https") && url.host != null && url.userInfo == null) {
                runCatching { CustomTabsIntent.Builder().build().launchUrl(ctx, url) }.onFailure { problem() }
            } else scope.launch {
                val result = withContext(Dispatchers.IO) {
                    resolveLink(reader.root, doc.file, uri)?.takeIf { it.file.exists() }?.let { it to it.file.isDirectory }
                }
                if (result == null) problem()
                else if (result.first.file == doc.file) jump(result.first.anchor.orEmpty())
                else follow(result.first, result.second)
            }
        }
    }
    val images = remember(article) { RepoImages(reader.root, doc.file, article.pictures) }
    CompositionLocalProvider(LocalUriHandler provides handler) {
        Markdown(state = article.parsed, imageTransformer = images,
            annotator = markdownAnnotator(markdownAnnotatorConfig(inlineImageAsBlock = false)),
            components = markdownComponents(
                checkbox = { MarkdownCheckBox(it.content, it.node, it.typography.text) },
                codeFence = {
                    val builder = remember { Highlights.Builder().theme(SyntaxThemes.default(darkMode = true)) }
                    MarkdownHighlightedCodeFence(it.content, it.node, highlightsBuilder = builder)
                },
                paragraph = {
                    val centered = article.centers.any { range -> it.node.startOffset in range }
                    MarkdownParagraph(it.content, it.node, Modifier.fillMaxWidth(), it.typography.paragraph.copy(
                        textAlign = if (centered) TextAlign.Center else TextAlign.Start))
                }),
            error = { Notice("Cannot render Markdown", "Select Raw to read the source.") },
            success = { state, components, modifier ->
                LazyColumn(modifier, state = list, contentPadding = PaddingValues(18.dp)) {
                    article.yaml?.let { text ->
                        item {
                            var show by rememberSaveable { mutableStateOf(false) }
                            Card({ show = !show }, Modifier.fillMaxWidth()) {
                                Text(if (show) "Hide front matter" else "Show front matter", Modifier.padding(16.dp))
                                if (show) Text(text, Modifier.padding(16.dp), fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                    items(state.node.children.size) { i ->
                        val node = state.node.children[i]
                        val pos = node.startOffset
                        val fold = article.folds.find { it.start == pos }
                        if (article.folds.none { pos > it.start && pos < it.end && it.start !in expanded }) {
                            if (fold == null) MarkdownElement(node, components, state.content)
                            else TextButton({ expanded = if (pos in expanded) expanded - pos else expanded + pos }) {
                                Text((if (pos in expanded) "− " else "+ ") + fold.title)
                            }
                        }
                    }
                }
            })
    }
}
