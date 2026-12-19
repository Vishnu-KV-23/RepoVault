package dev.repovault

import java.io.*
import java.net.URI
import java.net.URL
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.lib.*
import org.eclipse.jgit.transport.PacketLineIn
import org.eclipse.jgit.transport.PacketLineOut

// See AndroidPackCursor in app/build.gradle.kts. end() is idempotent on Android.
object PackInflaters {
    @JvmStatic fun release(inflater: java.util.zip.Inflater?) { inflater?.end() }
}

data class Remote(val url: String, val host: String, val name: String)

fun parseRemote(input: String): Remote {
    val url = input.trim().trimEnd('/')
    require(!Regex("^(git@|ssh://|git://)", RegexOption.IGNORE_CASE).containsMatchIn(url)) {
        "SSH isn't supported yet, use the HTTPS URL"
    }
    val uri = runCatching { URI(url) }.getOrNull()
    require(uri != null && uri.scheme.equals("https", true) && uri.host != null &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
        uri.port in -1..65535 && uri.port != 0 && uri.path == uri.rawPath &&
        uri.path.removePrefix("/").split('/').let { parts ->
            parts.size >= 2 && parts.all { it.isNotBlank() && it != "." && it != ".." }
        }) { "Use an HTTPS URL like https://host/owner/repo without credentials" }
    val name = uri.path.substringAfterLast('/').removeSuffix(".git")
    require(name.isNotBlank() && name != "." && name != ".." && name != ".git" &&
        !name.endsWith(".cloning") && name.none { it in ":*?\"<>|\\" }) { "Invalid repository name" }
    return Remote(url, uri.rawAuthority.lowercase(), name)
}

data class CloneRequest(val remote: Remote, val folder: File, val name: String, val branch: String,
                        val shallow: Boolean, val user: String, val secret: String, val remember: Boolean) {
    override fun toString() = "CloneRequest(redacted)"
}

data class Transfer(val phase: String = "Connecting", val percent: Int? = null, val bytes: Long = 0)
class CloneProblem(val reason: String) : IOException(reason)

class GitTransfer(private val request: CloneRequest, private val password: String,
                  private val cancelled: () -> Boolean, private val progress: (Transfer) -> Unit) : ProgressMonitor {
    private var phase = "Connecting"
    private var total = 0
    private var current = 0
    private var bytes = 0L
    private var last = 0L
    @Volatile private var connection: HttpsURLConnection? = null
    fun disconnect() { connection?.disconnect() }
    override fun start(totalTasks: Int) = Unit
    override fun isCancelled() = cancelled()
    override fun beginTask(title: String, totalWork: Int) {
        phase = title
        current = 0
        total = totalWork
        last = 0
        update(0)
    }
    override fun update(completed: Int) {
        if (cancelled()) throw InterruptedIOException()
        current += completed
        val now = System.nanoTime()
        if (now - last > 150_000_000 || last == 0L) {
            progress(Transfer(phase, if (total > 0) (100L * current / total).toInt().coerceIn(0, 100) else null, bytes))
            last = now
        }
    }
    override fun endTask() { last = 0; update(0) }

    private var base = request.remote.url
    private fun exchange(endpoint: String, body: ByteArray? = null, consume: (InputStream) -> Unit) {
        for (attempt in 0..3) {
            update(0)
            val http = URL(base + endpoint).openConnection() as HttpsURLConnection
            connection = http
            try {
                http.instanceFollowRedirects = false
                http.connectTimeout = 20000
                http.readTimeout = 60000
                http.setRequestProperty("User-Agent", "git/RepoVault")
                http.setRequestProperty("Accept-Encoding", "identity")
                if (password.isNotEmpty()) {
                    val creds = request.user.ifBlank { "git" } + ":" + password
                    http.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString(creds.toByteArray()))
                }
                if (body != null) {
                    http.doOutput = true
                    http.setRequestProperty("Content-Type", "application/x-git-upload-pack-request")
                    http.setRequestProperty("Accept", "application/x-git-upload-pack-result")
                    http.outputStream.use { it.write(body) }
                }
                when (http.responseCode) {
                    200 -> { http.inputStream.buffered().use(consume); return }
                    401, 403 -> throw CloneProblem("Authentication required")
                    404 -> throw CloneProblem("Repository not found. Check the URL or retry with a token.")
                    301, 302, 307, 308 -> {
                        val target = http.getHeaderField("Location").orEmpty()
                        val remote = runCatching { parseRemote(target.removeSuffix(endpoint)) }.getOrNull()
                        if (!target.endsWith(endpoint) || remote?.host != request.remote.host)
                            throw CloneProblem("Use the repository’s final HTTPS URL")
                        base = remote.url
                    }
                    else -> throw CloneProblem("Git server returned HTTP " + http.responseCode)
                }
            } finally { http.disconnect(); connection = null }
        }
        throw CloneProblem("Too many redirects")
    }

    // JGit 5.13 understands shallow repositories but exposes no client depth setter.
    // Negotiate smart HTTP v0 explicitly, then feed the raw, non-thin pack to JGit.
    fun cloneInto(dir: File) {
        val refs = linkedMapOf<String, String>()
        var caps = emptyList<String>()
        exchange("/info/refs?service=git-upload-pack") { stream ->
            val input = PacketLineIn(stream)
            if (input.readString() != "# service=git-upload-pack" || !PacketLineIn.isEnd(input.readString()))
                throw CloneProblem("Server does not support Git smart HTTPS")
            while (true) {
                val line = input.readString()
                if (PacketLineIn.isEnd(line)) break
                if ('\u0000' in line) caps = line.substringAfter('\u0000').split(' ')
                val ref = line.substringBefore('\u0000').substringAfter(' ')
                val id = line.substringBefore(' ')
                if ((ref == "HEAD" || Repository.isValidRefName(ref)) && ObjectId.isId(id) && id != ObjectId.zeroId().name)
                    refs[ref] = id
            }
        }
        val head = caps.firstOrNull { it.startsWith("symref=HEAD:") }?.substringAfter(':')
            ?: refs.keys.firstOrNull { it.startsWith("refs/heads/") && refs[it] == refs["HEAD"] }
        val branch = request.branch.ifBlank { head?.removePrefix("refs/heads/") ?: "main" }
        val full = "refs/heads/$branch"
        if (!Repository.isValidRefName(full) || ((refs.isNotEmpty() || request.branch.isNotBlank()) && full !in refs))
            throw CloneProblem("Branch not found. Check the branch name.")
        val wanted = refs.filterKeys {
            if (request.shallow || request.branch.isNotBlank()) it == full
            else it.startsWith("refs/heads/") || it.startsWith("refs/tags/")
        }
        Git.init().setDirectory(dir).setInitialBranch(branch).call().use { git ->
            val repo = git.repository
            repo.config.apply {
                setBoolean("core", null, "symlinks", false)
                setBoolean("core", null, "filemode", false)
                setString("remote", "origin", "url", request.remote.url)
                setString("remote", "origin", "fetch", "+refs/heads/*:refs/remotes/origin/*")
                setString("branch", branch, "remote", "origin")
                setString("branch", branch, "merge", full)
                save()
            }
            if (wanted.isEmpty()) return
            if (request.shallow && "shallow" !in caps) throw CloneProblem("This server requires a full clone")
            val bytesOut = ByteArrayOutputStream()
            val out = PacketLineOut(bytesOut)
            wanted.values.distinct().forEachIndexed { index, id ->
                val options = if (index == 0) listOf("ofs-delta", "no-progress", "shallow")
                    .filter { it in caps && (it != "shallow" || request.shallow) }.joinToString("") { " $it" } else ""
                out.writeString("want $id$options\n")
            }
            if (request.shallow) out.writeString("deepen 1\n")
            out.end()
            out.writeString("done\n")
            beginTask("Receiving pack", 0)
            exchange("/git-upload-pack", bytesOut.toByteArray()) { stream ->
                val input = PacketLineIn(stream)
                if (request.shallow) {
                    val boundaries = mutableListOf<String>()
                    while (true) {
                        val line = input.readString()
                        if (PacketLineIn.isEnd(line)) break
                        val id = line.removePrefix("shallow ")
                        require(ObjectId.isId(id))
                        boundaries.add(id)
                    }
                    if (boundaries.isNotEmpty()) File(repo.directory, "shallow").writeText(boundaries.joinToString("\n", postfix = "\n"))
                }
                if (input.readString() != "NAK") throw CloneProblem("Server rejected the Git request")
                val counter = object : FilterInputStream(stream) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val n = super.read(b, off, len)
                        if (n > 0) bytes += n
                        update(0)
                        return n
                    }
                }
                repo.newObjectInserter().use { inserter ->
                    inserter.newPackParser(counter).apply { setObjectChecking(true) }.parse(this)
                    inserter.flush()
                }
            }
            for ((ref, id) in wanted) {
                update(0)
                val local = ref.replaceFirst("refs/heads/", "refs/remotes/origin/")
                val result = repo.updateRef(local).apply { setNewObjectId(ObjectId.fromString(id)) }.update()
                if (result != RefUpdate.Result.NEW) throw CloneProblem("Cannot store branch or tag on this filesystem")
            }
            git.reset().setMode(ResetCommand.ResetType.HARD).setRef(wanted.getValue(full))
                .setProgressMonitor(this).call()
        }
    }
}
