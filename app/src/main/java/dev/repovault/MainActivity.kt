@file:OptIn(ExperimentalMaterial3Api::class)
package dev.repovault

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as SystemSettings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.*
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.*
import java.io.File
import kotlinx.coroutines.*

private val palette = darkColorScheme(
    primary = Color(0xFF61E4BF), onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF154C41), onPrimaryContainer = Color(0xFFA4F7DC),
    secondary = Color(0xFF9CCDDD), secondaryContainer = Color(0xFF213E46),
    onSecondaryContainer = Color(0xFFC7F0FA), tertiary = Color(0xFFFFCA85),
    background = Color(0xFF090F10), surface = Color(0xFF0D1415),
    surfaceContainerLowest = Color(0xFF080D0E), surfaceContainerLow = Color(0xFF121C1D),
    surfaceContainer = Color(0xFF172223), surfaceContainerHigh = Color(0xFF202C2D),
    surfaceContainerHighest = Color(0xFF283536), surfaceVariant = Color(0xFF263536),
    onSurface = Color(0xFFE3EFEC), onSurfaceVariant = Color(0xFFA8BDB9),
    outline = Color(0xFF758985), outlineVariant = Color(0xFF344645)
)

class MainActivity : androidx.activity.ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val darkBars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(darkBars, darkBars)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            val model = viewModel { VaultModel((application as VaultApp).container) }
            MaterialTheme(colorScheme = palette) { Surface(Modifier.fillMaxSize()) { Vault(model) } }
        }
    }
}

@Composable
private fun Vault(vm: VaultModel) {
    val prefs by vm.settings.collectAsStateWithLifecycle()
    val disk by vm.storage.collectAsStateWithLifecycle()
    val p = prefs ?: return Loading()
    val storage = disk ?: return Loading()
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.deps.notices.collect { snackbar.showSnackbar(it) } }
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { vm.checkAccess() }
    val finish = { vm.deps.edit { it[Keys.onboarded] = true } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.checkAccess()
        finish()
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val grant: () -> Unit = {
        try {
            launcher.launch(Intent(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${ctx.packageName}")))
        } catch (_: android.content.ActivityNotFoundException) {
            runCatching { launcher.launch(Intent(SystemSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                .onFailure { vm.message("Open All files access in system settings") }
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (!p.onboarded) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Spacer(Modifier.height(56.dp))
                Icon(Icons.Rounded.FolderOpen, null, Modifier.size(64.dp), tint = palette.primary)
                Text("Your code, offline", style = MaterialTheme.typography.displaySmall)
                Text("RepoVault needs All files access so Git can clone and read repositories in folders you choose. Files in shared storage may be visible to other apps.")
                Text("Or use app storage. Those clones are removed when you uninstall RepoVault.")
                Button(onClick = grant, modifier = Modifier.fillMaxWidth()) { Text("Allow folder access") }
                OutlinedButton(onClick = finish, modifier = Modifier.fillMaxWidth()) { Text("Use app storage") }
            }
        } else NavHost(nav, "home") {
            composable("home") {
                Home(vm, storage, grant, { nav.navigate(route("browse", it, it)) }) { nav.navigate("settings") }
            }
            composable("browse/{root}/{path}") { entry ->
                val root = File(entry.arguments!!.getString("root")!!)
                Browser(root, File(entry.arguments!!.getString("path")!!), p.hidden, { nav.popBackStack() }) {
                    nav.navigate(route("read", root, it))
                }
            }
            composable("read/{root}/{path}?anchor={anchor}", arguments = listOf(
                androidx.navigation.navArgument("anchor") { type = androidx.navigation.NavType.StringType; nullable = true; defaultValue = null }
            )) { entry ->
                val args = entry.arguments!!
                val root = File(args.getString("root")!!)
                Viewer(root, File(args.getString("path")!!), args.getString("anchor"), p.wrap,
                    { nav.popBackStack() }) { link, directory ->
                    val dest = route(if (directory) "browse" else "read", root, link.file)
                    nav.navigate(dest + (link.anchor?.takeUnless { directory }?.let { "?anchor=" + Uri.encode(it) } ?: ""))
                }
            }
            composable("settings") { PreferencesPage(vm, p, storage, grant) { nav.popBackStack() } }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
fun Page(title: String, back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {},
         fab: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(Modifier.nestedScroll(scroll.nestedScrollConnection), topBar = {
        LargeTopAppBar(title = { Text(title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            navigationIcon = { if (back != null) IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = actions, scrollBehavior = scroll)
    }, floatingActionButton = fab) { pad -> Column(Modifier.padding(pad).fillMaxSize(), content = content) }
}

@Composable
fun Limited(storage: Storage, grant: () -> Unit) {
    if (!storage.shared) Surface(color = palette.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("App storage only • Clones removed on uninstall", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(grant) { Text("Grant access") }
        }
    }
}

@Composable
fun Toggle(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = change)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, null)
    }
}

@Composable
private fun PreferencesPage(vm: VaultModel, p: Settings, storage: Storage, grant: () -> Unit, back: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    if (picking && storage.shared) Picker(storage, { picking = false }) { dir ->
        vm.deps.edit { it[Keys.folder] = dir.path }
        picking = false
    }
    Page("Settings", back) {
        Limited(storage, grant)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card(Modifier.fillMaxWidth()) {
                ListItem(supportingContent = { Text(storage.folder.path) },
                    leadingContent = { Icon(Icons.Rounded.Folder, null, tint = palette.primary) },
                    modifier = Modifier.clickable(enabled = storage.shared) { picking = true }) { Text("Default folder") }
                Toggle("Always clone to default folder", p.always) { value -> vm.deps.edit { it[Keys.always] = value } }
                Toggle("Show hidden files", p.hidden) { value -> vm.deps.edit { it[Keys.hidden] = value } }
                Toggle("Wrap long lines by default", p.wrap) { value -> vm.deps.edit { it[Keys.wrap] = value } }
            }
            Text("Saved tokens", color = palette.primary, style = MaterialTheme.typography.titleMedium)
            if (p.hosts.isEmpty()) Text("No tokens saved on this device.")
            p.hosts.forEach { host ->
                ListItem(trailingContent = {
                    IconButton({ vm.deps.edit { it.remove(Keys.token(host)) } }) { Icon(Icons.Rounded.Delete, "Forget token for $host") }
                }) { Text(host) }
            }
        }
    }
}

fun route(screen: String, root: File, file: File) = "$screen/${Uri.encode(root.path)}/${Uri.encode(file.path)}"
