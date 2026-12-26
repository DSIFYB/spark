package android.content

import android.content.res.AssetManager
import java.io.File
import java.util.Properties

/** Host-only test doubles: exact preference/asset callers, NOT Android runtime. */
class Context(private val directory:File, val assets:AssetManager,
              private val denyWrite:Boolean=false,private val wrongType:Boolean=false){
    val applicationContext:Context get()=this
    fun getSharedPreferences(name:String,mode:Int):SharedPreferences{
        check(name=="spark_visual"&&mode==0)
        val file=File(directory,"$name.properties")
        fun read()=Properties().apply{if(file.isFile)file.inputStream().use(::load)}
        return object:SharedPreferences{
            override fun getString(key:String,defaultValue:String?):String?{
                if(wrongType)throw ClassCastException("fixture wrong preference type")
                return read().getProperty(key,defaultValue)
            }
            override fun edit()=object:SharedPreferences.Editor{
                val pending=Properties()
                override fun putString(key:String,value:String?):SharedPreferences.Editor=apply{
                    check(value!=null);pending[key]=value
                }
                override fun commit():Boolean{
                    if(denyWrite)return false
                    val props=read();props.putAll(pending);directory.mkdirs()
                    file.outputStream().use{props.store(it,null)}
                    return true
                }
            }
        }
    }
}
interface SharedPreferences{
    fun getString(key:String,defaultValue:String?):String?
    fun edit():Editor
    interface Editor{
        fun putString(key:String,value:String?):Editor
        fun commit():Boolean
    }
}
