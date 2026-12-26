package dev.lumen.chat
import java.io.File
fun main(args:Array<String>){
    SmokeHost().use{h->
        val a=h.imported(File(args.single()),"application/pdf")
        val d=h.documentBackend;check(d.describe(a).totalUnits==120)
        check("ZK-9071" !in a.text.take(800))
        var start=1;val hits=mutableListOf<DocumentHit>();var calls=0
        while(true){
            val result=d.search(a,"ZK-9071",start);hits+=result.hits;calls++
            start=result.nextStart?:break
            check(calls<=20)
        }
        check(hits.size==1&&hits.single().unit==113&&"6,284 мг/л" in hits.single().snippet)
        check(d.read(a,113,113).slices.single().let{it.unit==113&&"ZK-9071" in it.text&&"6,284 мг/л" in it.text})
        println("PASS actual bundled PDFBox/Spark DocumentAccess: physical units=120, unique late target p113, exact value, $calls bounded search call(s), actual retained read; host geometry/assets/log bridges only")
    }
}
