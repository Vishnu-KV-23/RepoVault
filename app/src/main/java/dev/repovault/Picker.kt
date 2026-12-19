package dev.repovault

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*

@Composable
fun Picker(storage: Storage, dismiss: () -> Unit, select: (File) -> Unit) {
    var path by rememberSaveable { mutableStateOf(storage.folder.path) }
    var folders by remember { mutableStateOf<List<File>?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf<String?>(null) }
    val dir = File(path)
    val scope = rememberCoroutineScope()
    LaunchedEffect(path) {
        error = null
        folders = null
        folders = withContext(Dispatchers.IO) {
            runCatching {
                require(dir.canonicalFile.toPath().startsWith(storage.base.canonicalFile.toPath()))
                if (!dir.exists()) emptyList() else dir.listFiles()!!.filter {
                    !Files.isSymbolicLink(it.toPath()) && it.isDirectory
                }.sortedBy { it.name.lowercase() }
            }.getOrNull()
        } ?: emptyList<File>().also { error = "Cannot browse this folder" }
    }
    fun choose(child: String?) {
        scope.launch {
            val destination = withContext(Dispatchers.IO) {
                runCatching {
                    val target = if (child == null) dir else File(dir, child)
                    require(target.canonicalFile.toPath().startsWith(storage.base.canonicalFile.toPath()))
                    require(target.mkdirs() || (child == null && target.isDirectory))
                    require(target.canWrite())
                    target.canonicalFile
                }.getOrNull()
            }
            name = null
            when {
                destination == null -> error = "Cannot create or use that folder"
                child == null -> select(destination)
                else -> path = destination.path
            }
        }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Choose folder") }, text = {
        Column {
            Text(path, style = MaterialTheme.typography.bodySmall)
            Row {
                IconButton({ path = dir.parent ?: storage.base.path }, enabled = dir != storage.base) {
                    Icon(Icons.Rounded.ArrowUpward, "Parent folder")
                }
                TextButton({ name = "" }) { Text("New folder") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (folders == null) LinearProgressIndicator()
            if (folders?.isEmpty() == true && error == null) Text("No subfolders")
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(folders.orEmpty(), key = { it.path }) {
                    ListItem(headlineContent = { Text(it.name) }, leadingContent = { Icon(Icons.Rounded.Folder, null) },
                        modifier = Modifier.clickable { path = it.path })
                }
            }
        }
    }, confirmButton = { TextButton({ choose(null) }) { Text("Select this folder") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
    name?.let { value ->
        AlertDialog({ name = null }, title = { Text("New folder") }, text = {
            OutlinedTextField(value, { name = it }, label = { Text("Folder name") }, singleLine = true)
        }, confirmButton = {
            TextButton({ choose(value) }, enabled = value.isNotBlank() && value != "." && value != ".." && '/' !in value && '\\' !in value) { Text("Create") }
        })
    }
}
