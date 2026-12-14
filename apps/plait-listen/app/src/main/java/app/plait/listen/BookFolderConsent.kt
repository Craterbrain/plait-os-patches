package app.plait.listen

import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.util.Locale

private fun prefs(context: Context) = context.getSharedPreferences("library", Context.MODE_PRIVATE)

internal fun bookWritePermissions(context: Context): Set<String> =
    prefs(context).getStringSet("bookWritePermissions", emptySet()).orEmpty().toSet()

internal fun setBookWritePermission(context: Context, folder: String, enabled: Boolean): Set<String> {
    val before = bookWritePermissions(context)
    val after = if (enabled) before + folder else before - folder
    prefs(context).edit().putStringSet("bookWritePermissions", after).apply()
    return after
}

internal fun requireBookConsent(context: Context, path: String) {
    val restricted = BookFolders.read(context) - bookWritePermissions(context)
    if (restricted.isEmpty()) return
    val file = File(path).canonicalFile
    val volumes = context.getSystemService(StorageManager::class.java).storageVolumes
    for (value in restricted) {
        val tree = Uri.parse(value)
        val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
        val folder = when {
            id == null -> null
            tree.authority == "com.android.externalstorage.documents" -> volumes.firstOrNull {
                if (it.isPrimary) id.substringBefore(':').equals("primary", true)
                else it.uuid.equals(id.substringBefore(':'), true)
            }?.directory?.let { File(it, id.substringAfter(':', "")) }
            tree.authority == "com.android.providers.downloads.documents" && id.startsWith("raw:/") ->
                File(id.removePrefix("raw:"))
            else -> null
        }?.canonicalFile
        val candidate = file.path.lowercase(Locale.ROOT)
        val root = folder?.path?.lowercase(Locale.ROOT)?.trimEnd('/')
        if (root == null || candidate == root || candidate.startsWith("$root/")) {
            throw IOException("Allow saving details to files for the book folder in Settings first.")
        }
    }
}

internal fun savedAudioPaths(context: Context): Set<String> =
    context.getSharedPreferences("mp3FileDetails", Context.MODE_PRIVATE).getStringSet("paths", emptySet()).orEmpty()
