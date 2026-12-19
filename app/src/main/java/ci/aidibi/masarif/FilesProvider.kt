package ci.aidibi.masarif

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/**
 * Hands single files of the app to another app, only for the moment that a permission is granted on its address:
 * the camera writes a photo into it, a viewer shows an attachment, WhatsApp takes the file to send.
 * content://ci.aidibi.masarif.files/att/<name> and /share/<name>. Nothing else can be reached.
 */
class FilesProvider : ContentProvider() {
    companion object {
        const val AUTH = "ci.aidibi.masarif.files"
        fun shareDir(ctx: Context): File = File(ctx.cacheDir, "share").apply { mkdirs() }
        fun uri(kind: String, name: String): Uri = Uri.parse("content://$AUTH/$kind/" + Uri.encode(name))
        fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "pdf" -> "application/pdf"
            "m4a" -> "audio/mp4"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    private fun file(uri: Uri): File? {
        val seg = uri.pathSegments
        val c = context
        if (seg.size != 2 || c == null) return null
        val dir = when (seg[0]) { "att" -> Db.attDir(c); "share" -> shareDir(c); else -> return null }
        val f = File(dir, seg[1])
        return if (f.canonicalPath.startsWith(dir.canonicalPath + File.separator)) f else null
    }

    override fun onCreate(): Boolean = true
    override fun getType(uri: Uri): String? = file(uri)?.let { mime(it.name) }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val f = file(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        cursor.addRow(cols.map { col -> when (col) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } })
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val f = file(uri) ?: return null
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
