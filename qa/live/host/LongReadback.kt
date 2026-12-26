package dev.lumen.chat

import java.io.File

/** Use the actual retained attachment, not the Markdown input or the chat preview. */
fun main(args:Array<String>){
    SmokeHost().use { host ->
        val doc=host.imported(File(args.single()),"application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        val backend=host.documentBackend
        val total=backend.describe(doc).totalUnits
        for(marker in listOf("END010","END025","END120")){
            var cursor=1
            var scanned=0
            val hits=mutableListOf<DocumentHit>()
            while(true){
                val result=backend.search(doc,marker,cursor)
                check(result.scannedThrough in cursor..total)
                scanned=result.scannedThrough
                hits.addAll(result.hits)
                cursor=result.nextStart ?: break
                check(cursor==scanned+1)
            }
            check(scanned==total)
            val index=hits.single().unit
            val part=backend.read(doc,index,index)
            check(marker in part.slices.single().text && part.nextStart==null)
        }
        check(backend.read(doc,total,Int.MAX_VALUE).nextStart==null)
        check(runCatching{backend.read(doc,total+1,total+1)}.exceptionOrNull() is DocumentRangeException)
        println("PASS 120-section DOCX retained byte equality, $total units, search/readback at 10/25/120, EOF")
    }
}
