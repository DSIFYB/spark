package android.database

/** Android Cursor extends java.io.Closeable; exact JARs call Kotlin IO use on it. */
interface Cursor : java.io.Closeable {
    fun moveToFirst(): Boolean
    fun getColumnIndex(columnName: String): Int
    fun getString(columnIndex: Int): String?
    fun isNull(columnIndex: Int): Boolean
    fun getLong(columnIndex: Int): Long
}
