package android.content

import android.net.Uri
import android.database.Cursor
import java.io.File
import java.io.InputStream

/** Test doubles for SAF entry points. Not used in Android builds. */
class Context(val noBackupFilesDir: File, val cacheDir: File, val contentResolver: ContentResolver) {
    val applicationContext: Context get() = this
}

abstract class ContentResolver {
    abstract fun getType(uri: Uri): String?
    abstract fun query(uri: Uri, projection: Array<String>?, selection: String?,
                       selectionArgs: Array<String>?, sortOrder: String?): Cursor?
    abstract fun openInputStream(uri: Uri): InputStream?
}
