package dev.lumen.chat

import java.io.File
import org.json.JSONObject

fun main(args:Array<String>){
    val out=File(args.single()).apply{mkdirs()}
    fun task(s:String)=WorkTask(title="fixture",prompt=s,baseUrl="https://fixture.invalid/v1",model="test",reasoning="high",autoOutputs=true)
    val formats=setOf(ArtifactFormat.DOCX,ArtifactFormat.PDF)
    val request="Предоставь DOCX и PDF"
    val course="Напиши курсовую на тему „Математический маятник“ на 15 страниц. Включи теорию, расчёты и график. $request."
    for(prompt in listOf(request,course,"Тема “Сравнение”. $request","Тема «Глава „А“». $request")){
        val intent=WorkDeliverables.requested(task(prompt))
        check(intent.files && intent.required==formats){"$prompt -> $intent"}
    }
    for(prompt in listOf("Объясни фразу „$request“","Только текст, без файлов. $request")){
        check(!WorkDeliverables.requested(task(prompt)).files){prompt}
    }
    val plan="""{"steps":[{"tool":"compose","title":"Compose","instruction":"Prepare confirmed content"},{"tool":"save_artifact","title":"Save","name":"report.docx","format":"docx"},{"tool":"save_artifact","title":"Save PDF","name":"report.pdf","format":"pdf"}]}"""
    check(WorkPlan.parse(plan,task(course)).mapNotNull{it.outputTarget?.format}.toSet()==formats)
    check(runCatching{WorkPlan.parse(plan.substringBeforeLast(",{")+"]}",task(course))}.isFailure)
    println("PASS course routing, quotes and plan")
    val game="Собери APK и ZIP с исходниками игры для Android"
    check(ProjectArchive.unsupportedDelivery(game)?.contains("APK не собран")==true)
    for(negative in listOf("Не создайте ZIP","Как собрать APK","Создай отчёт из ZIP","Объясни «собери APK»")){
        check(ProjectArchive.unsupportedDelivery(negative)==null){negative}
    }
    for(explicit in listOf("Сгенерируй APK","Подготовь ZIP","Сохрани проект в ZIP","assemble APK","send ZIP"))check(ProjectArchive.unsupportedDelivery(explicit)!=null){explicit}
    check(ProjectArchive.unsupportedDelivery("Создай проект, но не APK")==null)
    check(ProjectArchive.unsupportedDelivery("Создай ZIP, но APK не нужен")?.startsWith("ZIP")==true)
    check(ProjectArchive.unsupportedDelivery(listOf(game,"Не надо APK, только исходники"))==null)
    check(ProjectArchive.unsupportedDelivery(listOf(game,"Не надо APK"))?.startsWith("ZIP")==true)
    check(ProjectArchive.unsupportedDelivery(listOf(game,"Только исходники"))==null)
    check(ProjectArchive.unsupportedDelivery(listOf(game,"Не надо APK и ZIP"))==null)
    check(ProjectArchive.unsupportedDelivery(listOf(game,"Только исходники","Собери APK"))?.startsWith("APK")==true)
    check(ProjectArchive.unsupportedDelivery(listOf(game,"Объясни «не надо APK»"))?.startsWith("APK")==true)
    check(ProjectArchive.unsupportedDelivery(listOf(game,"Как собрать APK"))?.startsWith("APK")==true)
    SmokeHost().use{h->
        val job=h.repo.createWorkTask("Fixture",game,baseUrl="https://fixture.invalid/v1",model="fixture-synthetic",autoOutputs=true,teamMode=true)
        val result=checkNotNull(WorkRunner.run(job.id,ApiCall(),WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,writeArtifact=h.repo::writeArtifact,codingTool=h::coding,model={current,_,_,emit->
            check(current.modelCalls==1){"unsupported non-coding plan must not request a fake result"}
            emit("""{"steps":[{"tool":"compose","title":"Compose","instruction":"Return result"}]}""");null
        })))
        check(result.status==WorkStatus.FAILED&&result.artifacts.isEmpty()&&result.error?.contains("APK не собран")==true)
    }
    val root=File("qa/complex401/game")
    val sources=root.walkTopDown().filter{it.isFile}.map{it.relativeTo(root).invariantSeparatorsPath}
        .sortedBy{if(it=="settings.gradle.kts")"" else it}.toList()
    check(sources.size==5)
    for(count in listOf(1,sources.size))SmokeHost().use{h->
        val job=h.repo.createWorkTask("Orbit",game,baseUrl="https://fixture.invalid/v1",
            model="fixture-synthetic",autoOutputs=true,teamMode=true)
        // Deterministic replies only. Actual WorkRunner, receipts, storage and ZIP.
        val result=checkNotNull(WorkRunner.run(job.id,ApiCall(),WorkBackend(
            get=h.repo::get,checkpoint=h.repo::checkpoint,writeArtifact=h.repo::writeArtifact,
            codingTool=h::coding,model={current,_,_,emit->
                val index=current.modelCalls-2
                emit(when{
                    index<0->"""{"coding_workspace":"requested"}"""
                    index<count->{
                        val path=sources[index]
                        CodingToolProtocol.MARKER+"\n"+JSONObject().put("tool","file_write")
                            .put("path",path).put("content",File(root,path).readText())
                    }
                    index==count->"Готово. APK и ZIP созданы."
                    else->error("unexpected repeat")
                })
                null
            })))
        check(result.status==WorkStatus.FAILED && result.modelCalls==count+2){
            "unexpected status ${result.status} calls=${result.modelCalls} error=${result.error}"
        }
        val workspace=checkNotNull(h.repo.openCodingWorkspace(job.id))
        val files=workspace.list()
        check(files.map{it.path}.toSet()==sources.take(count).toSet()){result.error.orEmpty()}
        val revision=ProjectArchive.revision(files)
        val zip=ProjectArchive.create(workspace,revision)
        File(out,if(count==1)"partial.zip" else "Orbit.zip").writeBytes(zip)
        workspace.write("changed.txt","new version")
        check(runCatching{ProjectArchive.create(workspace,revision)}.isFailure)
    }
    println("PASS WorkRunner rejects fake builds, preserves sources and exports an exact ZIP snapshot")
    val prompt=File("qa/live/visual/visual-tasks.jsonl").readLines().map(::JSONObject).single{it.getString("id")=="V02"}.getString("prompt")
    val svg=checkNotNull(LocalAffineChart.parse(prompt)?.svg)
    for(unsafe in listOf("Нарисуй график: точки (٠;٠), (١;٢), прямую y=2x.", "Нарисуй график: точки (0;٠), (1;2), прямую y=2x.", "Нарисуй график: точки (0;0), (1;2), прямую y=٢x.")){
        check(StaticAffinePlot.parse(unsafe)==null){"non-ASCII digits must fall back safely"}
    }
    check(LocalAffineChart.parse(prompt.replace("(1;2)","(1;3)"))==null)
    check(LocalAffineChart.parse(prompt.replace("2x","2.0059x"))==null)
    File(out,"V02.widget.txt").writeText(svg)
    val content=File(out,"course.md").readText().replace("@PAGE@",WorkDocumentText.PAGE_BREAK)
    val doc=File(out,"Pendulum.docx")
    doc.outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,content,it,true)}
    DocumentExportVerification.verify(doc,ArtifactFormat.DOCX,DocumentExportPlan.parse(ArtifactFormat.DOCX,content,true))
    println("PASS V02 local route and DOCX verification")
}
