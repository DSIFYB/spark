package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private class SourceFixtureResolver(private val dir:File):ContentResolver(){
    private fun path(uri:Uri)=File(dir,uri.path).canonicalFile.also{check(it.parentFile==dir.canonicalFile)}
    override fun getType(uri:Uri)=if(path(uri).extension=="docx")
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" else "text/plain"
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor=object:Cursor{
        val file=path(uri)
        override fun moveToFirst()=true
        override fun getColumnIndex(columnName:String)=when(columnName){"_display_name"->0;"_size"->1;else->-1}
        override fun getString(columnIndex:Int)=file.name
        override fun isNull(columnIndex:Int)=false
        override fun getLong(columnIndex:Int)=file.length()
        override fun close(){}
    }
    override fun openInputStream(uri:Uri):InputStream=path(uri).inputStream()
}
private fun draft(id:String,files:List<WorkInput>,parent:String?=null)=JSONObject().apply{
    put("version",7);put("id",id);put("title","Fixture");put("prompt","Read selected originals")
    put("files",JSONArray(files.map(WorkInputCodec::encode)));parent?.let{put("parentId",it)}
}
fun main(){
    val home=Files.createTempDirectory("spark-longdoc-source").toFile()
    val nb=File(home,"nb").apply{mkdirs()}
    val picked=File(home,"picked").apply{mkdirs()}
    val ctx=Context(nb,File(home,"cache").apply{mkdirs()},SourceFixtureResolver(picked))
    val store=WorkspaceRepository(ctx)
    val importer=AttachmentImporter(ctx)
    val sourceDir=File(nb,"spark_workspace_v1/source_inputs")
    val owner=newLocalId()
    val tail="DISTINCT_LATE_SOURCE_SENTINEL"
    val raw=("Long original line русский 中文 🧬 ".repeat(6000)+"\n"+tail).toByteArray()
    for(i in 1..4)File(picked,"source$i.txt").writeBytes(raw)
    fun blob(input:WorkInput)=File(sourceDir,input.id)
    fun select(i:Int,which:String=owner)=store.importWorkInput(which,Uri("content","source$i.txt"),
        WorkspaceRepository.MAX_INPUT_CHARS,importer)
    try{
        val selection=(1..4).map{select(it)}
        check(selection.all{it.original!=null&&it.truncated&&it.text.length<=24000&&tail !in it.text})
        check(selection.sumOf{it.text.length}<=96_000&&selection.map{it.id}.distinct().size==4)
        check(selection.all{blob(it).readBytes().contentEquals(raw)})
        check(!File(nb,"lumen_local_v1/originals").exists())
        check(store.sweepUnreferencedWorkSources()&&selection.all{blob(it).exists()})
        check(runCatching{store.saveSourceDraft(draft(newLocalId(),selection))}.isFailure)
        check(runCatching{store.createWorkTask("wrong draft","not allowed",selection,sourceDraftId=newLocalId())}.isFailure)
        check(store.saveSourceDraft(draft(owner,selection)))
        val durable=File(nb,"spark_work_compose_draft.json")
        check(JSONObject(durable.readText()).getJSONArray("files").let{a->(0 until a.length()).map{WorkInputCodec.decode(a.getJSONObject(it))}}==selection)
        check(runCatching{store.createWorkTask("wrong persisted draft","not allowed",selection,sourceDraftId=newLocalId())}.isFailure)
        val a=store.createWorkTask("A","Read all four originals",selection,sourceDraftId=owner)
        val b=store.createWorkTask("B","Explicitly selected same draft again",selection,sourceDraftId=owner)
        val unrelated=store.createWorkTask("C","No attachments")
        val reopened=WorkspaceRepository(ctx)
        check(reopened.get(a.id)?.files==selection&&reopened.get(b.id)?.files==selection)
        check(reopened.openWorkOriginal(unrelated.id,selection[0].id)==null)
        check(reopened.openWorkOriginal(a.id,newLocalId())==null)
        check(reopened.openWorkOriginal("../outside",selection[0].id)==null)
        val first=selection.first()
        check(reopened.openWorkOriginal(a.id,first.id)?.contentEquals(raw)==true)
        check(runCatching{AttachmentImporter(ctx).loadOriginal(checkNotNull(first.documentAttachment()))}.isFailure)
        val access=DocumentAccess(ctx,originalLoader={attachment->checkNotNull(reopened.openWorkOriginal(a.id,attachment.id))})
        val descriptor=checkNotNull(first.documentAttachment())
        val info=access.describe(descriptor)
        check(info.totalUnits>1)
        check(access.read(descriptor,info.totalUnits,info.totalUnits).slices.any{tail in it.text})
        val altered=raw.clone().also{it[0]=(it[0].toInt() xor 1).toByte()}
        blob(first).writeBytes(altered)
        check(runCatching{reopened.openWorkOriginal(a.id,first.id)}.isFailure)
        blob(first).writeBytes(raw)
        println("PASS actual SAF import four 100k+ originals, exact bytes and bounded previews, draft ownership, reopen, late-source read, hash and Chat scope isolation")

        val replacement=newLocalId()
        check(store.saveSourceDraft(draft(replacement,emptyList())))
        check(selection.all{blob(it).exists()})
        check(store.deleteWorkTask(a.id)==WorkDeleteResult.DELETED&&selection.all{blob(it).exists()})
        check(store.deleteWorkTask(b.id){false}==WorkDeleteResult.CLEANUP_PENDING)
        check(store.get(b.id)==null&&selection.all{blob(it).exists()})
        val marker=File(nb,"spark_workspace_v1/work_deleted/${b.id}.json")
        check(JSONObject(marker.readText()).getJSONArray("sources").length()==4)
        store.finishDeletedWork{true}
        check(!marker.exists()&&selection.none{blob(it).exists()})
        println("PASS task/draft shared refs survive reset and sibling deletion; source IDs persisted in tombstone, interrupted deletion retries")

        val secondOwner=newLocalId()
        val second=select(1,secondOwner)
        val before=durable.readBytes()
        AtomicFile.dropCommit={it==durable}
        check(runCatching{store.saveSourceDraft(draft(secondOwner,listOf(second)))}.isFailure)
        AtomicFile.dropCommit={false}
        check(durable.readBytes().contentEquals(before)&&blob(second).isFile)
        check(store.sweepUnreferencedWorkSources()&&blob(second).isFile)
        check(store.saveSourceDraft(draft(secondOwner,listOf(second))))
        check(store.saveSourceDraft(draft(newLocalId(),emptyList())))
        check(!blob(second).exists())
        println("PASS failed draft publication preserves old durable draft and pending source; explicit removal after confirmed save reclaims")

        val thirdOwner=newLocalId()
        val third=select(2,thirdOwner)
        val taskFile=File(nb,"spark_workspace_v1/tasks/${unrelated.id}.json")
        val valid=taskFile.readBytes()
        taskFile.writeText("{ corrupt")
        check(!store.discardWorkOriginal(third.id)&&blob(third).isFile)
        val unknown=File(sourceDir,"not-app-owned.dat").apply{writeText("preserve")}
        check(!store.sweepUnreferencedWorkSources()&&blob(third).isFile&&unknown.isFile)
        taskFile.writeBytes(valid)
        check(store.sweepUnreferencedWorkSources()&&!blob(third).exists()&&unknown.readText()=="preserve")
        val priorCount=sourceDir.listFiles().orEmpty().size
        check(runCatching{store.importWorkInput(newLocalId(),Uri("content","absent.txt"),24_000,importer)}.isFailure)
        check(!WorkSourceLifecycle.importing(nb)&&sourceDir.listFiles().orEmpty().size==priorCount)
        val legacy=WorkInput(newLocalId(),"old.txt","text/plain","saved old prefix",true)
        val legacyDecoded=WorkInputCodec.decode(WorkInputCodec.encode(legacy))
        check(legacyDecoded==legacy&&legacyDecoded.original==null)
        val legacyTask=store.createWorkTask("Legacy","Old prefix",listOf(legacy))
        check(store.openWorkOriginal(legacyTask.id,legacy.id)==null)
        println("PASS corrupt references fail closed; cold reclaimer preserves unknown files, import failure releases lease, legacy prefix-only compatibility")

        // Actual large structured Word source, rather than a synthetic ID.
        // DOCX units are paragraphs, never pretend they are rendered pages.
        val word=File(picked,"long.docx")
        java.util.zip.ZipOutputStream(word.outputStream()).use{zip->
            zip.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
            val xml=buildString{
                append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
                for(i in 1..150){
                    append("<w:p><w:r><w:t>Paragraph ").append(i).append(" ")
                    if(i==140)append("LATE_WORD_SELECTED_SENTINEL ")
                    append("Long word source content. ".repeat(110))
                    append("</w:t></w:r></w:p>")
                }
                append("</w:body></w:document>")
            }
            zip.write(xml.toByteArray());zip.closeEntry()
        }
        val wordOwner=newLocalId()
        val input=store.importWorkInput(wordOwner,Uri("content","long.docx"),24_000,importer)
        check(input.original!=null&&input.truncated&&"LATE_WORD_SELECTED_SENTINEL" !in input.text)
        check(store.saveSourceDraft(draft(wordOwner,listOf(input))))
        val task=store.createWorkTask("Word","Read late paragraphs",listOf(input),
            baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true,sourceDraftId=wordOwner)
        val attachment=checkNotNull(input.documentAttachment())
        val reader=DocumentAccess(ctx,originalLoader={checkNotNull(WorkspaceRepository(ctx).openWorkOriginal(task.id,it.id))})
        val infoWord=reader.describe(attachment)
        check(infoWord.kind==DocumentUnitKind.DOCX_PARAGRAPH&&infoWord.totalUnits==150)
        check(reader.read(attachment,140,140).slices.single().text.contains("LATE_WORD_SELECTED_SENTINEL"))
        fun choice(task:WorkTask,prompt:String)=WorkFollowupContext.sourceSelection(task,prompt)
        check((choice(task,"сделай 7 лабораторную из файла") as WorkFollowupContext.SourceSelection.Selected).files==listOf(input))
        check((choice(task,"по прикреплённому документу") as WorkFollowupContext.SourceSelection.Selected).files==listOf(input))
        check((choice(task,"прочитай long.docx.") as WorkFollowupContext.SourceSelection.Selected).files==listOf(input))
        check(choice(task,"сделай 7 лабораторную")==WorkFollowupContext.SourceSelection.None)
        check(choice(task,"не читай long.docx")==WorkFollowupContext.SourceSelection.None)
        check(choice(task,"сделай не из файла")==WorkFollowupContext.SourceSelection.None)
        check(choice(task,"прочитай название long.docx, но не файл")==WorkFollowupContext.SourceSelection.None)
        check(choice(task,"переведи фразу 'сделай из файла'")==WorkFollowupContext.SourceSelection.None)
        check(choice(task,"сделай из файла other.pdf")==WorkFollowupContext.SourceSelection.Ambiguous)
        check(choice(task.copy(files=listOf(input,input.copy(id=newLocalId(),name="second.docx"))),"сделай из файла")==WorkFollowupContext.SourceSelection.Ambiguous)
        val plan=checkNotNull(store.checkpoint(task.id,0L){it.copy(status=WorkStatus.PLANNING,modelCalls=1)})
        val stepRead=WorkStep(title="Read",tool=WorkTool.READ_DOCUMENT,fileId=input.id,status=WorkStepStatus.COMPLETED,
            output=DocumentToolProtocol.info("d1",infoWord).toString())
        val answer=WorkStep(title="Answer",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,output="A verified fixture answer.")
        val running=checkNotNull(store.checkpoint(task.id,plan.revision){it.copy(status=WorkStatus.RUNNING,steps=listOf(stepRead,answer))})
        val completed=checkNotNull(store.checkpoint(task.id,running.revision){it.copy(status=WorkStatus.COMPLETE)})
        check(store.saveSourceDraft(draft(newLocalId(),emptyList())))
        fun follow(prompt:String,url:String=completed.baseUrl,model:String=completed.model)=store.createWorkTask(
            "Follow up",prompt,listOf(input),baseUrl=url,model=model,autoOutputs=true,continueFromTaskId=completed.id)
        check(runCatching{follow("сделай 7 лабораторную")}.isFailure)
        check(runCatching{follow("сделай 7 лабораторную из файла","https://other.invalid/v1")}.isFailure)
        check(runCatching{follow("сделай 7 лабораторную из файла",model="other")}.isFailure)
        val successor=follow("сделай 7 лабораторную из файла")
        check(store.openWorkOriginal(successor.id,input.id)?.contentEquals(word.readBytes())==true)
        check(successor.documentReceipts.isEmpty())
        check(store.deleteWorkConversation(task.id)==WorkDeleteResult.DELETED&&!blob(input).exists())
        println("PASS actual 150-paragraph DOCX via Work import/task/reopen reader/deletion; late paragraph beyond preview")
        println("PASS explicit same-scope follow-up ('сделай 7 лабораторную из файла'), no implicit or ambiguous/cross-provider/model source")

        val chatOriginal=importer.importFile(Uri("content","source1.txt"),retainOriginal=true).copy(text="Preview",truncated=true)
        val legacyAttachment=chatOriginal.copy(originalPath="",originalSha256="")
        fun contextText(file:ChatAttachment)=ContextBuilder.build(
            listOf(ChatMessage("user","Inspect",attachments=listOf(file))),ChatSettings()).messages.joinToString("\n"){it.text}
        check("В контекст передан только извлечённый фрагмент" in contextText(chatOriginal))
        check("Импортирован не весь файл" in contextText(legacyAttachment))
        println("PASS actual retained Chat source marker is truthful; legacy prefix marker stays unchanged")
    }finally{
        AtomicFile.dropCommit={false}
        home.deleteRecursively()
    }
}
