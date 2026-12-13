package io.github.kosni68.xlseditor.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/** What the app knows about a document before opening it. */
data class DocumentInfo(val name: String?, val size: Long?, val canWrite: Boolean)

/** Reads and writes documents through the Storage Access Framework. */
class DocumentFiles(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver

    /** Name, size and whether the app may overwrite the document. Never throws. */
    fun info(uri: Uri): DocumentInfo {
        var name: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIndex = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !c.isNull(nameIndex)) name = c.getString(nameIndex)
                    val sizeIndex = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !c.isNull(sizeIndex)) size = c.getLong(sizeIndex)
                }
            }
        }
        return DocumentInfo(name ?: fallbackName(uri), size, canWrite(uri))
    }

    private fun canWrite(uri: Uri): Boolean {
        val granted = context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return false
        if (!runCatching { DocumentsContract.isDocumentUri(context, uri) }.getOrDefault(false)) return true
        val flags = runCatching {
            resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null
            }
        }.getOrNull() ?: return true
        return flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0
    }

    private fun fallbackName(uri: Uri): String? =
        uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast('\\')?.substringAfterLast(':')?.takeIf { it.isNotBlank() }

    /** Keeps access across restarts; returns false when the provider does not allow it. */
    fun takePermission(uri: Uri): Boolean {
        val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return runCatching { resolver.takePersistableUriPermission(uri, readWrite) }.isSuccess ||
            runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
    }

    fun hasPersistedPermission(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    fun releasePermission(uri: Uri) {
        val held = resolver.persistedUriPermissions.firstOrNull { it.uri == uri } ?: return
        var flags = 0
        if (held.isReadPermission) flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (held.isWritePermission) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.releasePersistableUriPermission(uri, flags) }
    }

    fun openInput(uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())

    /**
     * Writes the document to a private temporary file first, so a failure while
     * producing it never leaves a truncated file behind, then copies it over [uri].
     */
    fun write(uri: Uri, writer: (OutputStream) -> Unit) {
        val temp = File.createTempFile("save-", ".tmp", context.cacheDir)
        try {
            temp.outputStream().buffered().use(writer)
            openOutput(uri).use { out -> temp.inputStream().use { it.copyTo(out) } }
        } finally {
            temp.delete()
        }
    }

    private fun openOutput(uri: Uri): OutputStream {
        // "wt" truncates; some providers only know "rwt" or "w" (which may not truncate,
        // so it comes last).
        for (mode in listOf("wt", "rwt")) {
            try {
                resolver.openOutputStream(uri, mode)?.let { return it }
            } catch (e: SecurityException) {
                throw e
            } catch (_: Exception) {
                // Mode not supported by this provider: try the next one.
            }
        }
        return resolver.openOutputStream(uri, "w") ?: throw FileNotFoundException(uri.toString())
    }
}
