package android.database

interface Cursor : AutoCloseable {
    fun moveToFirst(): Boolean
    fun getColumnIndex(columnName: String): Int
    fun getString(columnIndex: Int): String?
    fun isNull(columnIndex: Int): Boolean
    fun getLong(columnIndex: Int): Long
}
