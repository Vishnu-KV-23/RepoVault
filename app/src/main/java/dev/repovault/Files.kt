package dev.repovault

import java.io.File
import java.net.URI

enum class FileKind { Markdown, Pdf, Image, Text, Binary }
private val images = setOf("png", "jpg", "jpeg", "bmp", "gif", "svg", "ico", "webp")
private val special = setOf("dockerfile", "makefile", "license", ".gitignore", "gradle.properties")

fun extensionKind(file: File) = when (file.extension.lowercase()) {
    "md", "mdx", "markdown", "mdown", "mkd" -> FileKind.Markdown
    "pdf" -> FileKind.Pdf
    in images -> FileKind.Image
    else -> FileKind.Text
}

fun binary(file: File): Boolean = file.inputStream().use { input ->
    val bytes = ByteArray(8192)
    var offset = 0
    while (offset < bytes.size) {
        val count = input.read(bytes, offset, bytes.size - offset)
        if (count <= 0) break
        offset += count
    }
    (0 until offset).any { bytes[it] == 0.toByte() }
}

fun classify(file: File): FileKind {
    val kind = if (file.name.lowercase() in special) FileKind.Text else extensionKind(file)
    return if ((kind == FileKind.Text || kind == FileKind.Markdown) && binary(file)) FileKind.Binary else kind
}

data class LocalLink(val file: File, val anchor: String?)

fun resolveLink(root: File, document: File, link: String): LocalLink? = runCatching {
    val uri = URI(link.replace(" ", "%20"))
    require(!uri.isAbsolute && uri.rawAuthority == null && !uri.path.startsWith('/') && '\\' !in uri.path)
    val relative = if (uri.path.isEmpty()) document else File(document.parentFile, uri.path)
    LocalLink(inside(root, relative), uri.fragment)
}.getOrNull()
