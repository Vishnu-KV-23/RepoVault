package dev.repovault

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class Repo(val dir: File, val url: String, val branch: String, val modified: Long, val size: Long? = null)

fun inside(root: File, file: File): File {
    val canonical = file.canonicalFile
    require(canonical.toPath().startsWith(root.canonicalFile.toPath())) { "Outside repository" }
    return canonical
}

fun File.isLink() = Files.isSymbolicLink(toPath())

fun isRepository(dir: File): Boolean {
    val git = File(dir, ".git")
    return !dir.isLink() && dir.isDirectory && !git.isLink() && git.isDirectory &&
        !(dir.name.startsWith('.') && dir.name.endsWith(".cloning"))
}

private fun metadata(dir: File): Repo {
    fun read(path: String) = runCatching {
        val f = inside(dir, File(dir, ".git/$path"))
        if (!f.isFile || f.length() > 512 * 1024) "" else f.readText()
    }.getOrDefault("")
    val head = read("HEAD").trim()
    var origin = false
    val url = read("config").lineSequence().map { it.trim() }.firstNotNullOfOrNull { line ->
        if (line.startsWith('[')) origin = line.equals("[remote \"origin\"]", true)
        if (origin && line.substringBefore('=').trim().equals("url", true))
            line.substringAfter('=').trim().trim('"').substringBefore('?').substringBefore('#')
                .replace(Regex("://[^/]*@"), "://") else null
    }
    val branch = if (head.startsWith("ref: refs/heads/")) head.removePrefix("ref: refs/heads/")
        else head.take(10).ifBlank { "Unknown branch" }
    return Repo(dir, url ?: "Local repository", branch, maxOf(dir.lastModified(), File(dir, ".git").lastModified()))
}

fun scan(folder: File, custom: Set<String>): List<Repo> {
    val children = if (folder.exists()) folder.listFiles() ?: error("Folder inaccessible") else emptyArray()
    return (children.asList() + custom.map(::File)).filter(::isRepository)
        .distinctBy { it.canonicalPath }.map(::metadata).sortedBy { it.dir.name.lowercase() }
}

fun removeTree(dir: File) {
    if (!dir.exists() && !dir.isLink()) return
    Files.walkFileTree(dir.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
        override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
            Files.delete(file)
            return java.nio.file.FileVisitResult.CONTINUE
        }
        override fun postVisitDirectory(path: java.nio.file.Path, exc: java.io.IOException?): java.nio.file.FileVisitResult {
            if (exc != null) throw exc
            Files.delete(path)
            return java.nio.file.FileVisitResult.CONTINUE
        }
    })
}

data class Library(val items: List<Repo> = emptyList(), val busy: Boolean = true, val error: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class)
class Repositories(private val deps: AppContainer, private val scope: CoroutineScope, storage: StateFlow<Storage?>) {
    private val revision = MutableStateFlow(0)
    fun refresh() { revision.update { it + 1 } }
    val library = combine(storage.filterNotNull(), deps.settings.filterNotNull().map { it.custom }.distinctUntilChanged(), revision) { disk, custom, _ ->
        disk to custom.filter { File(it).toPath().normalize().startsWith(disk.base.toPath()) }.toSet()
    }.transformLatest { (disk, custom) ->
        emit(Library())
        try {
            var repos = scan(disk.folder, custom)
            emit(Library(repos, false))
            for ((index, repo) in repos.withIndex()) {
                var size = 0L
                var latest = repo.modified
                repo.dir.walkTopDown().onEnter { !it.isLink() }.forEach {
                    currentCoroutineContext().ensureActive()
                    if (!it.isLink() && it.isFile) {
                        size += it.length()
                        latest = maxOf(latest, it.lastModified())
                    }
                }
                repos = repos.toMutableList().apply { set(index, repo.copy(size = size, modified = latest)) }
                emit(Library(repos, false))
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { emit(Library(busy = false, error = true)) }
    }.flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.Eagerly, Library())

    fun delete(dir: File) {
        scope.launch(Dispatchers.IO) {
            try {
                require(library.value.items.any { it.dir == dir } && isRepository(dir))
                removeTree(dir)
                deps.edit { it[Keys.custom] = it[Keys.custom].orEmpty() - dir.path }
            } catch (_: Exception) { deps.notices.emit("Could not completely remove this repository") }
            refresh()
        }
    }
}
