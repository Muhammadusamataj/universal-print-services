package app.uprint.android

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Minimal storage for the encrypted sync copies (SAF today, WebDAV/S3 can implement this later). */
interface SyncStorage {
    fun list(): List<String>
    fun exists(name: String): Boolean
    fun read(name: String): InputStream
    fun write(name: String, write: (OutputStream) -> Unit)
    fun delete(name: String)
}

/** Plain folder storage: used by tests and by any mounted folder. */
class FolderSyncStorage(private val root: File) : SyncStorage {
    init { root.mkdirs() }
    override fun list(): List<String> = root.listFiles { f -> f.isFile }.orEmpty().map { it.name }
    override fun exists(name: String) = File(root, name).isFile
    override fun read(name: String): InputStream = File(root, name).inputStream()
    override fun write(name: String, write: (OutputStream) -> Unit) { File(root, name).outputStream().use(write) }
    override fun delete(name: String) { File(root, name).delete() }
}

/** User-picked folder through the Storage Access Framework: no account and no server. */
class SafSyncStorage(private val ctx: Context, treeUri: Uri) : SyncStorage {
    private val root: DocumentFile = DocumentFile.fromTreeUri(ctx, treeUri) ?: error("Cannot open the chosen folder")

    override fun list(): List<String> = root.listFiles().filter { it.isFile }.mapNotNull { it.name }

    override fun exists(name: String) = root.findFile(name)?.isFile == true

    override fun read(name: String): InputStream {
        val f = root.findFile(name) ?: error("Missing $name")
        return ctx.contentResolver.openInputStream(f.uri) ?: error("Cannot read $name")
    }

    override fun write(name: String, write: (OutputStream) -> Unit) {
        val f = root.findFile(name) ?: root.createFile("application/octet-stream", name) ?: error("Cannot create $name")
        ctx.contentResolver.openOutputStream(f.uri)?.use(write) ?: error("Cannot write $name")
    }

    override fun delete(name: String) { root.findFile(name)?.delete() }
}

private val Context.syncDs by preferencesDataStore("sync")

/** The chosen sync folder (a persistable SAF tree URI) and adapter. Passwords are never stored. */
class SyncPrefs(private val ctx: Context) {
    private val treeKey = stringPreferencesKey("tree_uri")
    private val modeKey = stringPreferencesKey("sync_mode")
    private val urlKey = stringPreferencesKey("dav_url")
    private val userKey = stringPreferencesKey("dav_user")
    val treeUri: Flow<String?> = ctx.syncDs.data.map { it[treeKey] }
    val mode: Flow<String> = ctx.syncDs.data.map { it[modeKey] ?: MODE_SAF }
    val davUrl: Flow<String> = ctx.syncDs.data.map { it[urlKey] ?: "" }
    val davUser: Flow<String> = ctx.syncDs.data.map { it[userKey] ?: "" }
    suspend fun setTree(uri: String?) { ctx.syncDs.edit { if (uri == null) it.remove(treeKey) else it[treeKey] = uri } }
    suspend fun setMode(mode: String) { ctx.syncDs.edit { it[modeKey] = mode } }
    suspend fun setDavUrl(url: String) { ctx.syncDs.edit { it[urlKey] = url } }
    suspend fun setDavUser(user: String) { ctx.syncDs.edit { it[userKey] = user } }

    companion object {
        const val MODE_SAF = "saf"
        const val MODE_WEBDAV = "webdav"
    }
}
