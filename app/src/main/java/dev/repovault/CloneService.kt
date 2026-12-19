package dev.repovault

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.text.format.Formatter
import androidx.datastore.preferences.core.*
import java.io.File
import java.net.*
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class CloneState(val progress: Transfer? = null, val error: String? = null, val result: File? = null)
private val pending = stringPreferencesKey("pending")
private val marker = stringPreferencesKey("marker")

internal fun cloneFailure(error: Exception): String {
    val causes = generateSequence<Throwable>(error) { it.cause }.toList()
    val messages = causes.joinToString { it.message.orEmpty() }
    return when {
        error is CloneProblem -> error.reason
        "ENOSPC" in messages || "No space" in messages -> "Storage is full. Free space and retry."
        error is java.nio.file.FileAlreadyExistsException -> "Destination already exists"
        error is SecurityException || error is java.nio.file.AccessDeniedException || "EACCES" in messages ->
            "Folder permission missing. Check Settings."
        causes.any { it is UnknownHostException || it is SocketException || it is SocketTimeoutException } ->
            "Cannot reach server. Check your connection."
        error is java.security.GeneralSecurityException -> "Saved token unavailable. Remove it in Settings and retry."
        else -> "Clone failed. Check network, disk space and unsupported or conflicting filenames."
    }
}

class Clones(private val deps: AppContainer) {
    val state = MutableStateFlow(CloneState())
    @Volatile var request: CloneRequest? = null
        private set
    @Volatile private var transfer: GitTransfer? = null
    @Volatile private var cancelled = false
    private val cleanup = deps.scope.launch {
        System.setProperty("user.home", deps.app.filesDir.path)
        val prefs = deps.store.data.first()
        val temp = prefs[pending]?.let(::File) ?: return@launch
        val id = prefs[marker] ?: return@launch
        runCatching {
            if (temp.name.startsWith('.') && temp.name.endsWith(".cloning") && !temp.isLink() &&
                File(temp, id).isFile) removeTree(temp)
            deps.store.edit { it.remove(pending); it.remove(marker) }
        }.onFailure { deps.notices.emit("Could not clear an interrupted clone") }
    }

    fun start(value: CloneRequest) {
        if (request != null) return
        request = value
        cancelled = false
        state.value = CloneState(Transfer())
        try { deps.app.startForegroundService(Intent(deps.app, CloneService::class.java)) }
        catch (_: Exception) { failed("Cannot start clone. Keep RepoVault open and try again.") }
    }
    fun failed(error: String) { request = null; state.value = CloneState(error = error) }
    fun cancel() {
        cancelled = true
        deps.scope.launch { transfer?.disconnect() }
    }

    suspend fun execute(req: CloneRequest, notify: (Transfer) -> Unit) {
        cleanup.join()
        val target = File(req.folder, req.name)
        val temp = File(req.folder, ".${req.name}.cloning")
        var created = false
        val id = ".repovault-" + UUID.randomUUID()
        var outcome = CloneState()
        try {
            require(inside(req.folder, target).parentFile == req.folder.canonicalFile)
            if (target.exists() || target.isLink()) throw CloneProblem("Destination already exists")
            if (!req.folder.isDirectory) Files.createDirectories(req.folder.toPath())
            val token = req.secret.ifEmpty { deps.token(req.remote.host).orEmpty() }
            Files.createDirectory(temp.toPath())
            created = true
            File(temp, id).createNewFile()
            deps.store.edit { it[pending] = temp.path; it[marker] = id }
            val worker = GitTransfer(req, token, { cancelled }) {
                state.value = CloneState(it)
                notify(it)
            }
            transfer = worker
            worker.cloneInto(temp)
            if (cancelled) throw CancellationException()
            if (target.exists() || target.isLink()) throw CloneProblem("Destination already exists")
            Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            created = false
            File(target, id).delete()
            outcome = CloneState(result = target)
            runCatching {
                deps.store.edit {
                    it[Keys.custom] = it[Keys.custom].orEmpty() + target.path
                    it.remove(pending)
                    it.remove(marker)
                }
                if (req.remember && req.secret.isNotBlank()) deps.saveToken(req.remote.host, req.secret)
            }.onFailure { deps.notices.emit("Clone complete, but could not save preferences") }
        } catch (e: Exception) {
            if (!cancelled) outcome = CloneState(error = cloneFailure(e))
        } finally {
            if (created) runCatching { removeTree(temp) }.onFailure { deps.notices.emit("Temporary folder cleanup failed") }
            transfer = null
            request = null
            state.value = outcome
        }
    }
}

fun Transfer.label(context: android.content.Context) =
    phase + (percent?.let { " · $it%" } ?: "") + " · " + Formatter.formatShortFileSize(context, bytes)

class CloneService : Service() {
    private val deps get() = (application as VaultApp).container
    private val clones get() = deps.clones
    private var running = false
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(p: Transfer): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val cancel = PendingIntent.getService(this, 1, Intent(this, CloneService::class.java).setAction("cancel"), flags)
        return Notification.Builder(this, "clones").setSmallIcon(R.drawable.vault)
            .setContentTitle("Cloning ${clones.request?.name.orEmpty()}").setContentText(p.label(this))
            .setOnlyAlertOnce(true).setOngoing(true).setProgress(100, p.percent ?: 0, p.percent == null)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags))
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build()).build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "cancel") {
            clones.cancel()
            if (!running) stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        val req = clones.request ?: run { stopSelf(); return START_NOT_STICKY }
        manager.createNotificationChannel(NotificationChannel("clones", "Git clones", NotificationManager.IMPORTANCE_LOW))
        startForeground(17, notification(Transfer()), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        running = true
        deps.scope.launch {
            try {
                clones.execute(req) { p ->
                    if (manager.areNotificationsEnabled()) {
                        try { manager.notify(17, notification(p)) } catch (_: SecurityException) { /* Permission revoked */ }
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    running = false
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { clones.cancel(); stopSelf() }
}
