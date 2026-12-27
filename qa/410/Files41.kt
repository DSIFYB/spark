package dev.lumen.chat

import java.io.File
import java.util.concurrent.CancellationException

fun main(args:Array<String>){
    val out=File(args[0])
    SmokeHost(quickJsWorker=File(args[1])).use{h->
        val hay="Тест + тест + ТЕСТ"
        check(DocumentFind.next(hay,"тест",4)==DocumentFind.Hit(7,2,3))
        check(DocumentFind.next(hay,"тест",hay.length)==DocumentFind.Hit(0,1,3))
        check(DocumentFind.next(hay,"+",0)==DocumentFind.Hit(5,1,2))
        check(DocumentFind.next(hay,"",0)==null&&DocumentFind.next(hay,"нет",0)==null)
        val longEmoji="a".repeat(799)+"😊"+"b".repeat(100)+"😃"+"c".repeat(799)
        val clipped=SourceChange.between("",longEmoji).preview()
        check(clipped.toByteArray().decodeToString()==clipped)
        val samples=listOf("","x","😃","😊","a\n","\n","аб","a😊a","a😃a","a😊b")
        for(left in samples)for(right in samples){
            val prefix=left.commonPrefixWith(right)
            val a=left.substring(prefix.length)
            val b=right.substring(prefix.length)
            val end=a.commonSuffixWith(b).length
            check(SourceChange.between(left,right)==SourceChange(1+prefix.count{it=='\n'},a.dropLast(end),b.dropLast(end)))
        }
        println("PASS document find, wrap, literal symbols, clipped Unicode and 100 change pairs")
        val style=PageStyle("serif",14,25,150,true)
        check(style.header()=="[SPARK_PAGE serif 14 25 150 1]\n")
        for(side in listOf("left","center","right"))for(cover in listOf(true,false)){
            val opt=style.copy(footer=side,hideFirst=cover)
            check(PageStyle.split(opt.header()+"Body")==Pair(opt,"Body"))
        }
        check(runCatching{PageStyle.split("[SPARK_PAGE serif 14 25 150 1 middle 1]\nBody")}.isFailure)
        check(SourceChange.between("a\n😊b","a\n😃b")==SourceChange(2,"😊","😃"))
        check(SourceChange.between("abba","aba")==SourceChange(1,"b",""))
        println("PASS legacy PDF header, 6 footer options and Unicode edits")
        val course=File(out,"course.md").readText().replace("@PAGE@",WorkDocumentText.PAGE_BREAK)
            .replace("**T = 2π √(L/g)**","\\[T=2\\pi\\sqrt{\\frac{L}{g}}\\]")
        val wordHeader="[SPARK_DOCX_STYLE v=2 font=TNR pt=14 line=1.5 margins_mm=25,25,25,25]\n"
        val text=wordHeader+course
        for(format in listOf(ArtifactFormat.DOCX,ArtifactFormat.PDF)){
            val header=if(format==ArtifactFormat.DOCX)wordHeader else style.header()
            val sample=header+"Тест и тест\n[PAGE_BREAK]\nТЕСТ"
            val plan60=DocumentReplacement.prepare(format,sample,"тест","Пример")
            check(plan60.count==3&&plan60.value==header+"Пример и Пример\n[PAGE_BREAK]\nПример")
            check(DocumentReplacement.prepare(format,sample,"PAGE","PART").value==sample)
            check(runCatching{DocumentReplacement.prepare(format,sample,"тест","")}.isFailure)
            check(runCatching{DocumentReplacement.prepare(format,header+"я".repeat(1000),"я","x".repeat(250))}.isFailure)
            println("PASS $format replacement with protected layout, breaks, size and empty-section refusal")
            val plan=DocumentExportPlan.parse(format,header+course,true)
            check(plan.blocks==DocumentExportPlan.parse(format,course,true).blocks)
            for(bad in listOf(header.replace("14","80")+course,header+header+course,course+"\n"+header)){
                check(runCatching{DocumentExportPlan.parse(format,bad,true)}.isFailure)
            }
        }
        check(!DocxLayoutDirective.validFor(ArtifactFormat.DOCX,style.header()+course))
        check(!DocxLayoutDirective.validFor(ArtifactFormat.PDF,text))
        fun export(name:String,value:String){
            val file=File(out,"$name.docx")
            file.outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,value,it,true)}
            DocumentExportVerification.verify(file,ArtifactFormat.DOCX,DocumentExportPlan.parse(ArtifactFormat.DOCX,value,true))
        }
        export("Course",text)
        fun FormatEdit.applyTo(raw:String)=raw.replaceRange(start,end,insert)
        val plain="Результаты\nОбразец выдержал испытание."
        val heading=DocumentFormatting.heading(plain,0,10).applyTo(plain)
        check(DocumentFormatting.heading(heading,3,6).applyTo(heading)==plain)
        val begin=heading.indexOf("выдержал")
        val b=DocumentFormatting.bold(heading,begin,begin+8)
        val bold=b.applyTo(heading)
        check(DocumentFormatting.bold(bold,b.selectStart,b.selectEnd).applyTo(bold)==heading)
        val data=listOf(listOf("Материал","Нагрузка"),listOf("Сталь | A","750 Н"),listOf("Медь","420 Н"))
        val grid=DocumentFormatting.table(bold,data)
        check(DocumentStructure.parse(grid.insert).blocks.single() is DocumentStructure.Block.Table)
        val ready=grid.applyTo(bold)
        for(format in listOf(ArtifactFormat.DOCX,ArtifactFormat.PDF)){
            val header=if(format==ArtifactFormat.DOCX)wordHeader else style.header()
            check(runCatching{DocumentFormatting.bold(header+ready,1,3)}.isFailure)
            val blocks=DocumentExportPlan.parse(format,header+ready,true).blocks
            check((blocks.first() as DocumentStructure.Block.Paragraph).style.startsWith("Heading"))
            check((blocks[1] as DocumentStructure.Block.Paragraph).spans.any{it.bold&&it.text=="выдержал"})
            val table=blocks.last() as DocumentStructure.Block.Table
            check(table.rows.map{r->r.map{c->c.joinToString(""){it.text}}}==data)
        }
        check(runCatching{DocumentFormatting.table(plain,data+listOf(listOf("x")))}.isFailure)
        check(runCatching{DocumentFormatting.bold("😀",0,1)}.isFailure)
        check(runCatching{DocumentFormatting.heading("A\n[PAGE_BREAK]\nB",3,4)}.isFailure)
        check(runCatching{DocumentFormatting.bold("x".repeat(200000),0,1)}.isFailure)
        check(runCatching{DocumentFormatting.table("x".repeat(200000),data)}.isFailure)
        export("Formatted",wordHeader+ready)
        println("PASS heading and bold round trip, escaped table cells, limits, Unicode and protected metadata")
        export("Unnumbered",wordHeader.replace("]", " numbers=off]")+"# Страница\n\nТекст без номера")
        val src=EditableDocumentSource(DocumentOrigin(DocumentOriginKind.WORK,newLocalId(),newLocalId()),
            "Course.docx",ArtifactFormat.DOCX,text,chatArtifactDigest(text))
        val store=DocumentVersionStore(h.ctx)
        val old=store.read(src)
        val word="План расчёта"
        val at=text.indexOf(word)
        val captured=checkNotNull(DocumentEditPolicy.capture(src,old,1,text,1L,at,at+word.length,false))
        val proposal=DocumentProposal(captured,"Методика расчёта")
        check(DocumentEditPolicy.apply(src,old,1,text,2L,proposal)==null)
        val edit=checkNotNull(DocumentEditPolicy.apply(src,old,1,text,1L,proposal))
        check(edit==text.replaceFirst(word,proposal.replacement))
        val located=checkNotNull(DocumentFind.next(text,word,at))
        val selectedEdit=DocumentReplacement.prepare(ArtifactFormat.DOCX,text,word,proposal.replacement,located.start)
        check(located.start==at&&selectedEdit.count==1&&selectedEdit.value==edit)
        println("PASS selected replacement matches the version exported as Edited.docx")
        val difference=SourceChange.between(text,edit)
        check(difference.removed=="План" && difference.added=="Методика")
        check(difference.line==text.take(at).count{it==10.toChar()}+1)
        val next=checkNotNull(store.append(src,old,1,edit,DocumentEditKind.MANUAL,{true}))
        check(store.append(src,old,1,edit,DocumentEditKind.MANUAL,{true})==null)
        val recovered=DocumentVersionStore(h.ctx).read(src)
        check(recovered==next&&recovered.sourceAt(src,1)==text&&recovered.sourceAt(src,2)==edit)
        export("Edited",checkNotNull(recovered.sourceAt(src,2)))
        println("PASS style validation, both format plans, version persistence and stale edit rejection")
        val job=h.repo.createWorkTask("Recovery","Создай проект с файлом logic.js",
            baseUrl="https://fixture.invalid/v1",model="fixture-synthetic",autoOutputs=true,teamMode=true)
        val call=ApiCall()
        class ProcessDeath:Error()
        var interrupted=false
        try{
            WorkRunner.run(job.id,call,WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,
                writeArtifact=h.repo::writeArtifact,codingTool=h::coding,model={current,_,_,emit->
                    when(current.modelCalls){
                        1->emit("""{"coding_workspace":"requested"}""")
                        2->emit(CodingToolProtocol.MARKER+"\n"+"""{"tool":"file_write","path":"logic.js","content":"const n=4;"}""")
                        3->{
                            interrupted=true
                            throw ProcessDeath()
                        }
                        else->error("unexpected replay")
                    }
                    null
                }))
        }catch(_:ProcessDeath){}
        val restarted=WorkspaceRepository(h.ctx)
        check(restarted.recoverInterrupted()==1&&restarted.recoverInterrupted()==0)
        check(interrupted&&restarted.get(job.id)?.status==WorkStatus.INTERRUPTED){ "interrupted=$interrupted status=${restarted.get(job.id)?.status} error=${restarted.get(job.id)?.error}" }
        check(restarted.openCodingWorkspace(job.id)?.readText("logic.js")=="const n=4;")
        println("PASS interrupted Work recovery preserves the file without replay")
        val id=newLocalId()
        val base=File(h.root,"code").apply{mkdirs()}
        val files=CodingWorkspace(base,id)
        val fixture=File("qa/410/web")
        files.write("index.html",File(fixture,"index.html").readText())
        val invalid=CodingWorkspace(base,newLocalId())
        invalid.write("index.html","""<script src="first.js" src="second.js"></script>""")
        check(CodingPreview.bundle(invalid,"index.html").problemLines==listOf(1))
        check(CodingTerminal.run(invalid,"check-web index.html").exitCode!=0)
        val command="check-web index.html"
        check(CodingPreview.bundle(files,"index.html").problemLines==listOf(4,11))
        check(CodingTerminal.run(files,command).exitCode!=0)
        for(file in listOf("logic.js","game.js","game.css"))files.write(file,File(fixture,file).readText())
        val css=files.list().single{it.path=="game.css"}
        val changed=files.patch(css.path,"#14142b","#10132b",css.sha256)
        check(runCatching{files.write(css.path,"stale",css.sha256)}.isFailure)
        check(runCatching{files.write(css.path,"interrupted",changed.sha256){throw CancellationException()}}.exceptionOrNull() is CancellationException)
        val open=CodingWorkspace(base,id)
        check(open.readText(css.path)==File(fixture,css.path).readText().replace("#14142b","#10132b"))
        open.write("tests.js",open.readText("logic.js")+"\n"+File(fixture,"tests.js").readText())
        val test=CodingTerminal.run(open,"qjs tests.js",h::qjs)
        check(test.exitCode==0&&"PASS logic" in test.stdout){test.stderr}
        val (report,proof)=CodingTerminal.runWithEvidence(open,command,h::qjs){}
        check(proof==null&&report.exitCode==0&&"No JS" in report.stdout)
        val html=CodingPreview.bundle(open,"index.html")
        check(html.warnings.isEmpty())
        File(out,"Game.html").writeText(html.html)
        File(out,"Frame.html").writeText(InlineWidgetMarkup.page(html.html,true,false))
        File(out,"Game.zip").writeBytes(ProjectArchive.create(open,ProjectArchive.revision(open.list())))
        val revision=ProjectArchive.revision(open.list())
        fun asset(path:String)=File("app/src/main/assets",path).readBytes()
        val raw=OfflineApk.create(open,revision,::asset)
        File(out,"Game-unsigned.apk").writeBytes(raw)
        val same=CodingWorkspace(base,id)
        check(same.offlineProjectId==open.offlineProjectId)
        check(OfflineApk.create(same,revision,::asset).contentEquals(raw))
        val other=CodingWorkspace(base,newLocalId())
        for(file in open.list())other.write(file.path,open.readText(file.path))
        check(other.offlineProjectId!=open.offlineProjectId)
        val second=OfflineApk.create(other,revision,::asset)
        check(!second.contentEquals(raw))
        File(out,"Other-unsigned.apk").writeBytes(second)
        File(out,"ids.txt").writeText(open.offlineProjectId+"\n"+other.offlineProjectId+"\n")
        val archived=File(out,"Game.zip").readBytes()
        ProjectArchive.verify(archived,open.list())
        val central=java.nio.ByteBuffer.wrap(archived).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(archived.size-6)
        for(broken in listOf(archived.copyOf(archived.size-1),archived.copyOf(central),
            archived.clone().apply{this[central+46]=0},archived.clone().apply{this[central+16]=(this[central+16].toInt() xor 1).toByte()})){
            check(runCatching{ProjectArchive.verify(broken,open.list())}.isFailure)
        }
        println("PASS duplicate HTML resource rejected and truncated or altered ZIP directory rejected")
        check(runCatching{ProjectArchive.verify(archived,open.list().dropLast(1))}.isFailure)
        check(runCatching{ProjectArchive.verify(archived,open.list().map{it.copy(sha256="0".repeat(64))})}.isFailure)
        check(runCatching{ProjectArchive.verify(archived.copyOf(22),open.list())}.isFailure)
        println("PASS stable package per workspace, different IDs for identical projects, ZIP content checks")
        check(runCatching{OfflineApk.create(open,revision){byteArrayOf(1)}}.isFailure)
        open.write("new.js","// later")
        check(runCatching{OfflineApk.create(open,revision,::asset)}.isFailure)
        val htmlFile=open.list().single{it.path=="index.html"}
        open.patch("index.html","<title>Созвездия</title>","<title>Новые созвездия</title>",htmlFile.sha256)
        val current=ProjectArchive.revision(open.list())
        File(out,"Edited-unsigned.apk").writeBytes(OfflineApk.create(open,current,::asset))
        check(runCatching{OfflineApk.create(open,current){path->
            if(path.endsWith("runtime.b64"))open.write("during.js","// concurrent")
            asset(path)
        }}.isFailure)
        println("PASS unsigned offline package, stale and concurrent revisions and damaged template rejected")
        println("PASS stale and cancelled writes, reopen, QuickJS and local resource checks")
    }
}
