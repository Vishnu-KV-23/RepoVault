package dev.repovault

import android.app.Application
import androidx.compose.runtime.*
import android.content.Context
import android.os.Environment
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private val Context.preferences by preferencesDataStore("vault")

class VaultApp : Application(), coil3.SingletonImageLoader.Factory {
    override fun newImageLoader(context: Context) = imageLoader(context)
    lateinit var container: AppContainer
    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

data class Settings(
    val onboarded: Boolean = false,
    val folder: String = File(Environment.getExternalStorageDirectory(), "RepoVault").path,
    val always: Boolean = false,
    val hidden: Boolean = false,
    val wrap: Boolean = false,
    val hosts: List<String> = emptyList(),
    val custom: Set<String> = emptySet()
)

object Keys {
    val onboarded = booleanPreferencesKey("onboarded")
    val folder = stringPreferencesKey("folder")
    val always = booleanPreferencesKey("always")
    val hidden = booleanPreferencesKey("hidden")
    val wrap = booleanPreferencesKey("wrap")
    val custom = stringSetPreferencesKey("custom")
    fun token(host: String) = stringPreferencesKey("token.$host")
}

class AppContainer(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val store = app.preferences
    val clones by lazy { Clones(this) }
    val notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val settings = store.data.catch {
        if (it !is IOException) throw it
        notices.emit("Unable to load preferences")
        emit(emptyPreferences())
    }.map { p ->
        Settings(p[Keys.onboarded] ?: false, p[Keys.folder] ?: Settings().folder,
            p[Keys.always] ?: false, p[Keys.hidden] ?: false, p[Keys.wrap] ?: false,
            p.asMap().keys.map { it.name }.filter { it.startsWith("token.") }
                .map { it.removePrefix("token.") }.sorted(), p[Keys.custom].orEmpty())
    }.stateIn(scope, SharingStarted.Eagerly, null)

    fun edit(change: (MutablePreferences) -> Unit) {
        scope.launch {
            try { store.edit { change(it) } }
            catch (_: IOException) { notices.emit("Could not save settings") }
        }
    }

    private fun key(): SecretKey {
        val alias = "RepoVault.tokens"
        val provider = "AndroidKeyStore"
        val existing = KeyStore.getInstance(provider).apply { load(null) }.getKey(alias, null)
        return existing as? SecretKey ?: KeyGenerator.getInstance("AES", provider).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    suspend fun saveToken(host: String, token: String) = withContext(Dispatchers.IO) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(host.toByteArray())
        val value = Base64.encodeToString(cipher.iv + cipher.doFinal(token.toByteArray()), Base64.NO_WRAP)
        store.edit { it[Keys.token(host)] = value }
    }

    suspend fun token(host: String): String? = withContext(Dispatchers.IO) {
        val value = store.data.first()[Keys.token(host)] ?: return@withContext null
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(host.toByteArray())
        String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }
}

data class Storage(val shared: Boolean, val base: File, val folder: File)

class VaultModel(val deps: AppContainer) : ViewModel() {
    private val access = MutableStateFlow(Environment.isExternalStorageManager())
    var draft = Draft()
    var cloneDialog by mutableStateOf(false)
    val settings = deps.settings
    init { deps.clones }
    val storage = combine(access, settings.filterNotNull()) { shared, prefs ->
        val base = if (shared) Environment.getExternalStorageDirectory()
            else deps.app.getExternalFilesDir("repos") ?: File(deps.app.filesDir, "repos")
        Storage(shared, base, if (shared) File(prefs.folder) else base)
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val repos = Repositories(deps, viewModelScope, storage)
    fun checkAccess() { access.value = Environment.isExternalStorageManager() }
    fun message(value: String) { deps.notices.tryEmit(value) }
}
