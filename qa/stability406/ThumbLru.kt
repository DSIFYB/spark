package android.util

open class LruCache<K,V>(private val limit:Int){
    private val entries=LinkedHashMap<K,V>(16,.75f,true)
    protected open fun sizeOf(key:K,value:V)=1
    fun get(key:K):V?=entries[key]
    fun put(key:K,value:V):V?{
        val previous=entries.put(key,value)
        while(entries.entries.sumOf{sizeOf(it.key,it.value)}>limit)entries.remove(entries.keys.first())
        return previous
    }
    fun evictAll(){entries.clear()}
}
