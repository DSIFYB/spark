package dev.lumen.chat
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

private fun replace(s:String,q:String,r:String)=DocumentReplacement.prepare(ArtifactFormat.DOCX,s,q,r)
fun main(args:Array<String>){
    val mode=args.single()
    val start=System.nanoTime()
    when(mode){
        "mixed"->{
            val random=kotlin.random.Random(601)
            val endings=listOf("\r","\n","\r\n")
            val words=listOf("тЕст","ТЕСТ","теСт","😀","z","a","\t", " ", "тесттест")
            repeat(1000){n->
                val docx=n%2==0
                val format=if(docx)ArtifactFormat.DOCX else ArtifactFormat.PDF
                val head=if(docx)"[SPARK_DOCX_STYLE v=2 font=TNR pt=14 line=1.5 margins_mm=25,25,25,25]\n"
                    else "[SPARK_PAGE serif 14 25 150 1]\n"
                val raw=StringBuilder(head)
                val expected=StringBuilder(head)
                val offsets=mutableListOf<Int>()
                repeat(6){section->
                    if(section>0){
                        val divider=endings.random(random)+"  [PAGE_BREAK]\t"+endings.random(random)
                        raw.append(divider);expected.append(divider)
                    }
                    val line="X"+List(10){words.random(random)}.joinToString("")
                    var i=0
                    while(true){
                        val found=line.indexOf("тест",i,ignoreCase=true)
                        if(found<0)break
                        offsets.add(raw.length+found)
                        i=found+4
                    }
                    raw.append(line)
                    expected.append(line.replace("тест","💡",ignoreCase=true))
                }
                val input=raw.toString()
                val p=DocumentReplacement.prepare(format,input,"тест","💡")
                check(p.count==offsets.size&&p.value==expected.toString())
                val from=random.nextInt(input.length+1)
                val prior=DocumentFind.next(input,"тест",from,true)
                val j=offsets.indexOfLast{it<from}.let{if(it<0)offsets.lastIndex else it}
                check(prior==if(offsets.isEmpty())null else DocumentFind.Hit(offsets[j],j+1,offsets.size))
                if(prior!=null){
                    val one=DocumentReplacement.prepare(format,input,"тест","💡",prior.start)
                    check(one.count==1 && one.value==input.replaceRange(prior.start,prior.start+4,"💡"))
                }
                val hit=DocumentFind.next(input,"тест",from)
                val i=offsets.indexOfFirst{it>=from}.coerceAtLeast(0)
                check(hit==if(offsets.isEmpty())null else DocumentFind.Hit(offsets[i],i+1,offsets.size))
            }
            println("PASS 1000 seeded DOCX/PDF mixed-ending, Unicode and wrap cases")
        }
        "limits"->{
            check(replace("😀".repeat(100000),"😀","💡").value=="💡".repeat(100000))
            for((s,q,r) in listOf(Triple("a".repeat(200001),"a",""),Triple("a".repeat(200000),"a","Ь".repeat(512)),Triple("abc","a","\uD800"),Triple("abc","a","\uDC00"),Triple("a","a","a".repeat(513)),Triple("a","a".repeat(129),"x"))){
                check(runCatching{replace(s,q,r)}.exceptionOrNull() is IllegalArgumentException)
            }
        }
        "cr"->{
            val s="A\r[PAGE_BREAK]\rB\r[PA[PAGE_BREAK]GE_BREAK]\rC"
            check(WorkDocumentText.validStored(ArtifactFormat.DOCX,s))
            // The original reproducer would synthesize another marker.
            // Reject the whole change instead of returning a shifted boundary.
            check(runCatching{replace(s,"[PAGE_BREAK]","")}.exceptionOrNull() is IllegalArgumentException)
            for(sep in listOf("\r","\n","\r\n")){
                val raw="A"+sep+" \t[PAGE_BREAK]  "+sep+"B [PAGE_BREAK]!"
                val p=replace(raw,"[PAGE_BREAK]","")
                check(p.count==1 && p.value==raw.removeSuffix("[PAGE_BREAK]!")+"!")
                check(DocumentFind.next(raw,"[PAGE_BREAK]",0)==DocumentFind.Hit(raw.lastIndexOf("[PAGE_BREAK]"),1,1))
            }
            val mixed="a\r\n\r[PAGE_BREAK]\nB\rc\n"
            check(WorkDocumentText.sections(mixed)==listOf("a\n","B\nc\n"))
            check(replace(mixed,"c","d").value==mixed.replace("c","d"))
            check(WorkDocumentText.sections(("x\n[PAGE_BREAK]\n").repeat(149)+"y").size==150)
            check(!WorkDocumentText.validStored(ArtifactFormat.DOCX,("x\n[PAGE_BREAK]\n").repeat(150)+"y"))
        }
        "find"->{
            val s="[SPARK_DOCX_STYLE v=2 font=TNR pt=14 line=1.5 margins_mm=25,25,25,25]\nTNR\n[PAGE_BREAK]\nA"
            val hit=DocumentFind.next(s,"TNR",0)!!
            val p=replace(s,"TNR","Arial")
            println("find="+hit+" replace="+p.count)
            check(hit.total==p.count && hit.total==1 && hit.start==s.lastIndexOf("TNR"))
            check(DocumentFind.next(s,"SPARK_DOCX_STYLE",0)==null)
            fun refused(word:String,start:Int)=runCatching{
                DocumentReplacement.prepare(ArtifactFormat.DOCX,s,word,"X",start)
            }.exceptionOrNull() is IllegalArgumentException
            check(refused("TNR",s.indexOf("TNR")))
            check(refused("PAGE",s.indexOf("PAGE")))
            check(refused("TNR",hit.start+1))
            val many="Тест 😀 ТЕСТ тест"
            val last=DocumentFind.next(many,"тест",0,true)!!
            check(last.start==many.lastIndexOf("тест") && last.number==3)
            val second=DocumentFind.next(many,"тест",last.start,true)!!
            check(second.number==2 && second.start==many.indexOf("ТЕСТ"))
            check(DocumentReplacement.prepare(ArtifactFormat.DOCX,many,"тест","",second.start).value=="Тест 😀  тест")
            check(DocumentFind.next(many,"тест",last.start+4)?.start==0)
            println("PASS backward wrap, selected deletion, protected and stale offsets")
            val pdf="[SPARK_PAGE serif 14 25 150 1]\nserif"
            check(DocumentFind.next(pdf,"serif",0)==DocumentFind.Hit(pdf.lastIndexOf("serif"),1,1))
            check(DocumentReplacement.prepare(ArtifactFormat.PDF,pdf,"serif","body").value==pdf.dropLast(5)+"body")
        }
        "lines","normalize"->{
            val s="a"+"x\n".repeat(99990)+"[PAGE_BREAK]\nb"
            if(mode=="normalize") check(WorkDocumentText.normalize(ArtifactFormat.DOCX,s)==s) else check(replace(s,"a","z").count==1)
        }
        "parallel"->{
            val pool=Executors.newFixedThreadPool(4)
            try{
                val s="Я😀".repeat(66666)
                val jobs=(1..24).map{n->pool.submit(Callable{
                    val r=('a'+n).toString()
                    val p=replace(s,"я",r)
                    check(p.count==66666 && p.value==(r+"😀").repeat(66666))
                })}
                jobs.forEach{it.get()}
            }finally{pool.shutdownNow()}
        }
        "interrupt"->{
            val s="a".repeat(200000)
            val q="a".repeat(127)+"b"
            replace("x","x","y")
            val completed=AtomicBoolean()
            val cancelled=AtomicBoolean()
            val t=Thread{try{replace(s,q,"z");completed.set(true)}catch(_:CancellationException){cancelled.set(true)}}
            t.start()
            val deadline=System.nanoTime()+2_000_000_000L
            while(t.isAlive && t.stackTrace.none{it.fileName=="SourceChange.kt" && it.methodName=="scanMatches"} && System.nanoTime()<deadline) Thread.yield()
            check(t.isAlive)
            t.interrupt()
            t.join()
            println("returned after interrupt="+completed.get())
            check(!completed.get()&&cancelled.get())
        }
        else->error(mode)
    }
    println("PASS "+mode+" "+(System.nanoTime()-start)/1000000+" ms")
}
