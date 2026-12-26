package com.tom_roush.pdfbox.android

import android.content.Context
import java.io.File
import java.io.InputStream

/** Host-only Android asset bridge; the actual PDFBox parser/font resources
 * remain unchanged. Resolves packaged assets from their extracted directory. */
object PDFBoxResourceLoader {
    @JvmStatic fun init(context:Context) = Unit
    @JvmStatic fun isReady():Boolean=true
    @JvmStatic fun getStream(path:String):InputStream {
        val root=File(checkNotNull(System.getProperty("critic.pdfassets"))).canonicalFile
        val file=File(root,path.trimStart('/')).canonicalFile
        require(file.toPath().startsWith(root.toPath()))
        return file.inputStream()
    }
}
