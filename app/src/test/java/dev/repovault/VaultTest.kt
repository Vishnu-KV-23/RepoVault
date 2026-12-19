package dev.repovault

import com.mikepenz.markdown.model.State
import java.io.File
import java.nio.file.Files
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class VaultTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun launcherIsInstantiable() {
        assertTrue(android.app.Activity::class.java.isAssignableFrom(MainActivity::class.java))
        assertNotNull(MainActivity::class.java.getConstructor())
    }

    @Test fun normalizesUrlsAndDerivesNames() {
        val remote = parseRemote(" https://Host:8443/team/subgroup/hello.git/ \n")
        assertEquals("https://Host:8443/team/subgroup/hello.git", remote.url)
        assertEquals("host:8443", remote.host)
        assertEquals("hello", remote.name)
        assertEquals("hello.world", parseRemote("https://example.org/team/hello.world").name)
    }

    @Test fun refusesOtherProtocolsAndSensitiveUrls() {
        for (url in listOf("git@host:a/b", "ssh://host/team/r", "git://host/a/b")) {
            assertTrue(assertThrows(IllegalArgumentException::class.java) { parseRemote(url) }.message!!.contains("HTTPS"))
        }
        for (url in listOf("", "https://", "http://host/team/r", "https://host/repo",
            "https://u:p@host/t/r", "https://host/t/r?token=oops", "https://host/t/..",
            "https://host/t/.git", "https://host/t/%2e%2e%2fsecret", "https://host/t/r#ref")) {
            assertThrows(IllegalArgumentException::class.java) { parseRemote(url) }
        }
    }

    @Test fun routesFilesByType() {
        for (name in listOf("Dockerfile", "Makefile", "LICENSE", ".gitignore", "sample.kt", "notes")) {
            assertEquals(FileKind.Text, classify(temp.newFile(name).apply { writeText("sample") }))
        }
        for (ext in listOf("png", "JPG", "jpeg", "webp", "bmp", "svg", "gif", "ico"))
            assertEquals(FileKind.Image, classify(temp.newFile("pic.$ext")))
        assertEquals(FileKind.Pdf, classify(temp.newFile("file.PDF")))
        assertEquals(FileKind.Markdown, classify(temp.newFile("doc.MD")))
    }

    @Test fun sniffsOnlyFirstEightKiB() {
        val file = temp.newFile("unknown.zz")
        assertFalse(binary(file))
        val bytes = ByteArray(8193) { 65 }
        bytes[8192] = 0
        file.writeBytes(bytes)
        assertFalse(binary(file))
        bytes[8191] = 0
        file.writeBytes(bytes)
        assertEquals(FileKind.Binary, classify(file))
        file.writeBytes(byteArrayOf(0))
        assertTrue(binary(file))
    }

    @Test fun pathBoundariesAndTraversal() {
        val repo = temp.newFolder("repo")
        val other = temp.newFolder("repo2")
        assertEquals(repo.canonicalFile, inside(repo, File(repo, "sub/..")))
        assertThrows(IllegalArgumentException::class.java) { inside(repo, other) }
        assertThrows(IllegalArgumentException::class.java) { inside(repo, File(repo, "../repo2/token")) }
    }

    @Test fun linksResolveFromDocumentAndKeepFragment() {
        val root = temp.newFolder("project")
        val file = File(root, "docs/sub/guide.md")
        val link = resolveLink(root, file, "../more%20docs.md?view=1#first%20steps")!!
        assertEquals(File(root, "docs/more docs.md").canonicalFile, link.file)
        assertEquals("first steps", link.anchor)
        assertEquals(file.canonicalFile, resolveLink(root, file, "#here")!!.file)
        for (bad in listOf("../../../file", "%2e%2e/../../file", "/etc/passwd", "//host/img.png",
            "file:///etc/passwd", "https://example.org/", "content://private/path", "..\\..\\file"))
            assertNull(bad, resolveLink(root, file, bad))
    }

    @Test fun librarySkipsTemporaryFoldersDeduplicatesAndRedacts() {
        val base = temp.newFolder("base")
        val custom = temp.newFolder("custom")
        val repo = File(base, "A")
        for (dir in listOf(repo, custom, File(base, ".partial.cloning"), File(base, "nested/inner"))) {
            val git = File(dir, ".git")
            git.mkdirs()
            File(git, "HEAD").writeText("ref: refs/heads/fix/a\n")
            File(git, "config").writeText("[remote \"origin\"]\n\turl = https://user:secret@host/team/name.git?x=y\n")
        }
        val items = scan(base, setOf(repo.path, custom.path, "missing"))
        assertEquals(listOf("A", "custom"), items.map { it.dir.name })
        assertEquals("fix/a", items.first().branch)
        assertEquals("https://host/team/name.git", items.first().url)
    }

    @Test fun linksCannotEscapeViaSymlink() {
        val root = temp.newFolder("safe")
        val outside = temp.newFolder("outside")
        val target = File(outside, "keep.txt").apply { writeText("kept") }
        try { Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath()) }
        catch (e: Exception) { Assume.assumeNoException("Host lacks symlink privileges", e) }
        assertNull(resolveLink(root, File(root, "doc.md"), "link/keep.txt"))
        removeTree(root)
        assertTrue(target.isFile)
    }

    @Test fun markdownAstPreservesFencesAndIndexesHeadings() {
        val doc = article("---\nkey: value\n---\n# First steps\n\n<p align=\"center\"><img src=\"pic.png\" width=\"80\"></p>\n\n" +
            "![badge](https://img.shields.io/badge/test-green.svg)\n\n- [x] Task\n\n| a | b |\n| --- | --- |\n| 1 | 2 |\n\n" +
            "~~~kotlin\nval a = \"<img src='code'>\"\n~~~\n\n<details><summary>More</summary>\nbody\n</details>\n\n# First steps")
        assertEquals("key: value", doc.yaml)
        assertEquals(80, doc.pictures.values.single().width)
        assertEquals("More", doc.folds.single().title)
        assertTrue(doc.headings.keys.containsAll(listOf("first-steps", "first-steps-1")))
        val types = (doc.parsed as State.Success).node.children.map { it.type.toString() }
        assertTrue(types.toString(), types.any { "TABLE" in it })
        assertTrue(types.any { "CODE_FENCE" in it })
    }

    @Test fun cloneFailureExplainsDiskAndNetworkErrorsWithoutExposingDetails() {
        val full = java.nio.file.FileSystemException("private-path", null, "ENOSPC")
        assertEquals("Storage is full. Free space and retry.", cloneFailure(java.io.IOException(full)))
        assertEquals("Cannot reach server. Check your connection.",
            cloneFailure(java.io.IOException(java.net.UnknownHostException("private-host"))))
        assertEquals("Folder permission missing. Check Settings.",
            cloneFailure(java.nio.file.AccessDeniedException("private-path")))
    }

    @Test fun anchorOnlyOpensEnclosingDetails() {
        val doc = article("""
            ---
            label: test
            ---
            <details><summary>First</summary>

            ## Inside

            </details>

            <details><summary>Other</summary>
            unrelated
            </details>

            ## Outside
        """.trimIndent())
        assertEquals(listOf(doc.folds.first().start), doc.containingFolds(doc.headings.getValue("inside")))
        assertTrue(doc.containingFolds(doc.headings.getValue("outside")).isEmpty())
    }

    @Test fun largeSingleLinesStayBounded() {
        val data = "x".repeat(2 * 1024 * 1024)
        val text = TextPreview(data + "\nend")
        assertTrue(text.count > 1)
        assertEquals(data, (0 until text.count - 1).joinToString("") { text.line(it) })
        assertEquals("2", text.label(text.count - 1))
    }

    @Test fun lineIndexHandlesWindowsAndEmptyLines() {
        val preview = TextPreview("one\r\n\nthree\n")
        assertEquals(listOf("one", "", "three", ""), (0 until preview.count).map(preview::line))
    }
}
