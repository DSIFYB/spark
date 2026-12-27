package dev.lumen.chat

import java.io.File
import java.util.concurrent.CancellationException

fun main(args:Array<String>){
    val out=File(args[0])
    SmokeHost(quickJsWorker=File(args[1])).use{h->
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
        File(out,"Game-unsigned.apk").writeBytes(OfflineApk.create(open,revision,::asset))
        check(runCatching{OfflineApk.create(open,revision){byteArrayOf(1)}}.isFailure)
        open.write("new.js","// later")
        check(runCatching{OfflineApk.create(open,revision,::asset)}.isFailure)
        val current=ProjectArchive.revision(open.list())
        check(runCatching{OfflineApk.create(open,current){path->
            if(path.endsWith("runtime.b64"))open.write("during.js","// concurrent")
            asset(path)
        }}.isFailure)
        println("PASS unsigned offline package, stale and concurrent revisions and damaged template rejected")
        println("PASS stale and cancelled writes, reopen, QuickJS and local resource checks")
    }
}
