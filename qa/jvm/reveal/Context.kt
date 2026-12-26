package android.content

/** Test-only stand-in for exercising exact preference keys and defaults on JVM. */
class Context(private val folders:MutableMap<String,MemoryPreferences> = mutableMapOf()){
    fun getSharedPreferences(name:String,mode:Int):SharedPreferences {
        check(mode==MODE_PRIVATE)
        return folders.getOrPut(name){MemoryPreferences()}
    }
    fun getSystemService(@Suppress("UNUSED_PARAMETER") name:String):Any?=null
    companion object {
        const val MODE_PRIVATE:Int=0
        const val ACCESSIBILITY_SERVICE:String="accessibility"
    }
}

interface SharedPreferences{
    fun getBoolean(key:String,default:Boolean):Boolean
    fun getString(key:String,default:String?):String?
    fun edit():Editor
    interface Editor{
        fun putBoolean(key:String,value:Boolean):Editor
        fun putString(key:String,value:String?):Editor
        fun apply()
    }
}

class MemoryPreferences:SharedPreferences{
    private val data=mutableMapOf<String,Any?>()
    override fun getBoolean(key:String,default:Boolean)=if(data.containsKey(key))data[key] as Boolean else default
    override fun getString(key:String,default:String?)=if(data.containsKey(key))data[key] as String? else default
    override fun edit():SharedPreferences.Editor=object:SharedPreferences.Editor{
        private val staged=mutableMapOf<String,Any?>()
        override fun putBoolean(key:String,value:Boolean)=apply{staged[key]=value}
        override fun putString(key:String,value:String?)=apply{staged[key]=value}
        override fun apply(){data.putAll(staged)}
    }
}
