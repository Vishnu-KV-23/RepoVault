@file:OptIn(ExperimentalMaterial3Api::class)
package dev.repovault

import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.text.DateFormat

@Composable
fun Notice(title: String, detail: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Icon(Icons.Rounded.FolderOpen, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Home(vm: VaultModel, storage: Storage, grant: () -> Unit, open: (File) -> Unit, settings: () -> Unit) {
    val library by vm.repos.library.collectAsStateWithLifecycle()
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    Page("RepoVault", actions = {
        IconButton(settings) { Icon(Icons.Rounded.Settings, "Settings") }
    }, fab = {
        if (vm.deps.clones.state.collectAsStateWithLifecycle().value.progress == null)
            ExtendedFloatingActionButton(onClick = { vm.cloneDialog = true },
                modifier = Modifier.semantics { contentDescription = "Clone repository" },
                icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("Clone") })
    }) {
        Limited(storage, grant)
        CloneControls(vm, storage, open)
        PullToRefreshBox(library.busy, vm.repos::refresh, Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 104.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (library.items.isEmpty()) item {
                    Box(Modifier.fillParentMaxSize()) {
                        when {
                            library.busy -> Loading()
                            library.error -> Notice("Folder unavailable", "Check folder access in Settings, then pull to retry.")
                            else -> Notice("Your vault is empty", "Clone an HTTPS repository or choose a folder with existing repositories in Settings.")
                        }
                    }
                }
                items(library.items, key = { it.dir.path }) { repo ->
                    Card(Modifier.fillMaxWidth().combinedClickable(
                        onLongClickLabel = "Delete repository", onLongClick = { deleting = repo.dir.path },
                        onClick = { open(repo.dir) })) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Text(repo.dir.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                Text(repo.size?.let { Formatter.formatShortFileSize(LocalContext.current, it) } ?: "…",
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            Text(repo.url, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.AccountTree, "Branch", Modifier.size(16.dp))
                                Text(repo.branch, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.labelLarge)
                                Text(DateFormat.getDateTimeInstance(3, 3).format(repo.modified), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { path ->
        AlertDialog({ deleting = null }, title = { Text("Delete ${File(path).name}?") },
            text = { Text("This permanently deletes the entire local folder and all its contents.\n\n$path") },
            confirmButton = {
                TextButton({ vm.repos.delete(File(path)); deleting = null }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }, dismissButton = { TextButton({ deleting = null }) { Text("Keep") } })
    }
}
