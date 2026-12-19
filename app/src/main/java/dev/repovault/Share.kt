package dev.repovault

import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.*

@Composable
fun shareAction(root: File, file: File): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            try {
                val send = withContext(Dispatchers.IO) {
                    require(isRepository(root))
                    val safe = inside(root, file)
                    require(safe.isFile && safe.canRead())
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", safe)
                    Intent(Intent.ACTION_SEND).apply {
                        type = mime(safe, classify(safe))
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri(safe.name, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                context.startActivity(Intent.createChooser(send, "Share ${file.name}"))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, "Cannot share this file", Toast.LENGTH_SHORT).show() }
        }
    }
}

@Composable
fun FileMenu(root: File, file: File) {
    var expanded by remember { mutableStateOf(false) }
    val share = shareAction(root, file)
    Box {
        IconButton({ expanded = true }) { Icon(Icons.Rounded.MoreVert, "Options for ${file.name}") }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) },
                onClick = { expanded = false; share() })
        }
    }
}
