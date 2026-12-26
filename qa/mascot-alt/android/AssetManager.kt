package android.content.res

import java.io.File
import java.io.InputStream

class AssetManager(private val root:File){
    var opens=0;private set
    fun open(name:String):InputStream{
        check(name=="spark_mascot_alt_c.png")
        opens++
        return File(root,name).inputStream()
    }
}
