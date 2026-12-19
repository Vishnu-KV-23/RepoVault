package dev.repovault

import android.Manifest
import android.content.ClipboardManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.*

class Draft {
    var url by mutableStateOf("")
    var branch by mutableStateOf("")
    var user by mutableStateOf("")
    val token = TextFieldState()
    var remember by mutableStateOf(false)
    var shallow by mutableStateOf(false)
}

@Composable
fun CloneControls(vm: VaultModel, storage: Storage, open: (File) -> Unit) {
    val clones = vm.deps.clones
    val state by clones.state.collectAsStateWithLifecycle()
    val prefs = vm.settings.collectAsStateWithLifecycle().value ?: return
    var shown by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var conflict by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val draft = vm.draft
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(state.result, state.error) {
        state.result?.let {
            vm.draft = Draft()
            vm.repos.refresh()
            clones.state.value = CloneState()
            open(it)
        }
        if (state.error != null) { shown = true; advanced = true; error = state.error }
    }
    @Composable
    fun progressBar(p: Transfer) {
        Card(Modifier.padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(p.label(ctx), Modifier.weight(1f))
                TextButton(clones::cancel) { Text("Cancel") }
            }
            if (p.percent == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator({ p.percent / 100f }, Modifier.fillMaxWidth())
        }
    }
    val active = state.progress
    if (active != null) {
        progressBar(active)
        return
    }
    fun begin(dir: File, suffix: Boolean = false) {
        val remote = try { parseRemote(draft.url) } catch (e: IllegalArgumentException) { error = e.message; return }
        scope.launch {
            val name = withContext(Dispatchers.IO) {
                var name = remote.name
                var index = 2
                while (File(dir, name).exists() || File(dir, name).isLink()) {
                    if (!suffix) return@withContext null
                    name = "${remote.name}-$index"
                    index++
                }
                name
            }
            if (name == null) { conflict = File(dir, remote.name).path; return@launch }
            if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            shown = false
            error = null
            clones.start(CloneRequest(remote, dir, name, draft.branch.trim(), draft.shallow, draft.user.trim(), draft.token.text.toString(), draft.remember))
            draft.token.clearText()
        }
    }
    LaunchedEffect(vm.cloneDialog) { if (vm.cloneDialog) { shown = true; vm.cloneDialog = false } }
    if (!shown) return
    fun dismiss() {
        shown = false
        error = null
        vm.draft = Draft()
        clones.state.value = CloneState()
    }
    AlertDialog({ dismiss() }, title = { Text("Clone repository") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(draft.url, { draft.url = it; error = null }, singleLine = true,
                label = { Text("HTTPS URL") }, trailingIcon = {
                    IconButton({
                        draft.url = ctx.getSystemService(ClipboardManager::class.java).primaryClip
                            ?.getItemAt(0)?.text?.toString().orEmpty()
                        error = null
                    }) { Icon(Icons.Rounded.ContentPaste, "Paste URL") }
                })
            Text(if (prefs.always) storage.folder.path else "Choose a destination after tapping Clone", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            TextButton({ advanced = !advanced }) { Text(if (advanced) "Hide advanced options" else "Advanced options") }
            if (advanced) {
                OutlinedTextField(draft.branch, { draft.branch = it }, singleLine = true, label = { Text("Branch (remote HEAD)") })
                Toggle("Shallow clone (depth 1)", draft.shallow) { draft.shallow = it }
                OutlinedTextField(draft.user, { draft.user = it }, singleLine = true, label = { Text("Username (optional)") })
                OutlinedSecureTextField(state = draft.token, label = { Text("Token or password") })
                Toggle("Remember for this host", draft.remember) { draft.remember = it }
            }
        }
    }, confirmButton = {
        TextButton({
            try {
                parseRemote(draft.url)
                if (prefs.always) begin(storage.folder) else picking = true
            } catch (e: IllegalArgumentException) { error = e.message }
        }) { Text(if (error == null) "Clone" else "Retry") }
    }, dismissButton = { TextButton({ dismiss() }) { Text("Cancel") } })
    if (picking) Picker(storage, { picking = false }) { picking = false; begin(it) }
    conflict?.let { path ->
        AlertDialog({ conflict = null }, title = { Text("Folder already exists") }, text = { Text(path) },
            confirmButton = { TextButton({ conflict = null; begin(File(path).parentFile!!, true) }) { Text("Use numbered name") } },
            dismissButton = {
                TextButton({
                    conflict = null
                    scope.launch {
                        if (withContext(Dispatchers.IO) { isRepository(File(path)) }) { dismiss(); open(File(path)) }
                        else error = "Existing folder is not a repository"
                    }
                }) { Text("Open existing") }
            })
    }
}
