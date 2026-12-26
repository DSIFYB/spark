package android.content
import android.net.Uri
import android.database.Cursor
import android.content.res.AssetManager
import java.io.File
import java.io.InputStream
class Context(val noBackupFilesDir: File, val cacheDir: File, val contentResolver: ContentResolver, val assets: AssetManager) {
    val applicationContext: Context get() = this
}
abstract class ContentResolver {
    abstract fun getType(uri: Uri): String?
    abstract fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor?
    abstract fun openInputStream(uri: Uri): InputStream?
}
