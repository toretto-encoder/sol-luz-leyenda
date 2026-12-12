package com.toretto.soleilrecomp

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * ContentProvider ligero sin dependencias externas (sin AndroidX) para compartir
 * la tarjeta PNG de logros directamente con Telegram, WhatsApp u otras apps.
 */
class ShareCardProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String {
        val name = uri.lastPathSegment ?: ""
        return if (name.endsWith(".sllbackup", ignoreCase = true)) {
            "application/octet-stream"
        } else {
            "image/png"
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val file = resolveFile(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { null }
        for (i in cols.indices) {
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> row[i] = file.name
                OpenableColumns.SIZE -> row[i] = file.length()
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = resolveFile(uri) ?: throw FileNotFoundException("Tarjeta PNG no encontrada: $uri")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun resolveFile(uri: Uri): File? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment?.takeIf {
            (it.endsWith(".png", ignoreCase = true) || it.endsWith(".sllbackup", ignoreCase = true)) &&
                !it.contains("/") && !it.contains("..")
        } ?: return null
        val file = File(File(ctx.filesDir, "cards"), name)
        return if (file.exists() && file.isFile) file else null
    }

    companion object {
        const val AUTHORITY = "com.toretto.soleilrecomp.cardprovider"

        fun uriForCardFile(fileName: String): Uri =
            Uri.parse("content://$AUTHORITY/$fileName")
    }
}
