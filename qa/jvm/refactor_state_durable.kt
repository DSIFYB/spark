package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private object NoRefactorStateResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external connections")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external connections")
    override fun openInputStream(uri:Uri):InputStream?=error("no external connections")
}

fun main(){
    val home=Files.createTempDirectory("spark-confirmed-storage").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoRefactorStateResolver)
    val store=ChatStore(ctx)
    val repo=WorkspaceRepository(ctx)
    val tests=linkedMapOf<String,()->Unit>()
    fun generationFixture(dropWrite:Int):Triple<GenerationSnapshot,ChatThread,Int>{
        val first=store.newChat().copy(draft="Действительно новый черновик 🌗").also(store::saveChat)
        val next=ChatMessage("user",first.draft)
        val req=GenerationRequest(first,listOf(next),"Fixture",true,ChatSettings(model="fixture"),
            ApiConfig("https://unsupported.invalid/v1","fixture-key"),null,false,"")
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        var calls=0
        var writes=0
        AtomicFile.dropCommit={it.name=="${first.id}.json"&&++writes==dropWrite}
        GenerationRunner.run(ledger,job,GenerationBackend(
            save=store::saveChat,readImage={error("no external reads")},committed={},
            stream={_,_,_,delta->calls++;delta("Настоящий ответ 🌙");null},
            elapsedMillis={1L}))
        return Triple(checkNotNull(ledger.snapshot(first.id)),checkNotNull(store.getChat(first.id)),calls)
    }
    tests["Chat does not transmit or consume the draft after failed user-turn publish"]={
        val (end,durable,calls)=generationFixture(2)
        check(calls==0){"provider called after failed user-turn publication"}
        check(!end.committed&&end.failure?.contains("сохранить сообщение")==true)
        check(durable.messages.isEmpty()&&durable.draft=="Действительно новый черновик 🌗")
    }
    tests["Chat reports a failed assistant save but preserves the session response and durable user message"]={
        val (end,durable,calls)=generationFixture(3)
        check(calls==1&&end.committed)
        check(end.failure?.contains("сохранить ответ")==true){"missing unsaved response warning"}
        check(end.text=="Настоящий ответ 🌙"&&end.thread.messages.size==1)
        check(durable.messages.single().role=="user"&&durable.draft.isEmpty())
    }
    tests["Work checkpoint publication failure does not acknowledge a revision or consume the worker budget"]={
        val task=repo.createWorkTask("Fixture","Do useful work")
        val path="${task.id}.json"
        AtomicFile.dropCommit={it.name==path}
        var calls=0
        val attempted=runCatching{
            checkNotNull(repo.checkpoint(task.id,0L){it.copy(status=WorkStatus.PLANNING,modelCalls=1)})
            calls++
        }
        check(attempted.isFailure&&calls==0){"Work acknowledged a commit that never happened"}
        check(repo.get(task.id)==task)
        AtomicFile.dropCommit={false}
        val committed=repo.checkpoint(task.id,0L){it.copy(status=WorkStatus.PLANNING,modelCalls=1)}
        check(committed==repo.get(task.id)&&committed?.revision==1L&&committed.modelCalls==1)
    }
    tests["Work output publication verifies bytes, not just equal length, and preserves old contents on failure"]={
        var task=repo.createWorkTask("Fixture","Prepare output",outputFormat=ArtifactFormat.TXT)
        task=checkNotNull(repo.checkpoint(task.id,0L){it.copy(status=WorkStatus.PLANNING)})
        val text="Привет 🌙"
        val compose=WorkStep(title="Compose",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,output=text)
        val save=WorkStep(title="Save",tool=WorkTool.SAVE_ARTIFACT,status=WorkStepStatus.RUNNING)
        task=checkNotNull(repo.checkpoint(task.id,1L){it.copy(status=WorkStatus.RUNNING,steps=listOf(compose,save))})
        val artifact=repo.writeArtifact(task.id,save.id,"output",ArtifactFormat.TXT,text)
        val file=File(ctx.noBackupFilesDir,"spark_workspace_v1/outputs/${task.id}/${artifact.storageKey}")
        check(file.isFile)
        val previous=file.readBytes().map{0x78.toByte()}.toByteArray()
        file.writeBytes(previous)
        AtomicFile.dropCommit={it.name==file.name}
        check(runCatching{repo.writeArtifact(task.id,save.id,"output",ArtifactFormat.TXT,text)}.isFailure){"Unchanged equally sized output acknowledged"}
        check(file.readBytes().contentEquals(previous)&&repo.get(task.id)?.artifacts?.isEmpty()==true)
        AtomicFile.dropCommit={false}
        check(repo.writeArtifact(task.id,save.id,"output",ArtifactFormat.TXT,text).sizeBytes==previous.size.toLong())
        check(file.readText()==text)
    }
    tests["Successful records still preserve Unicode, prior IDs and legacy .bak recovery"]={
        val chat=store.newChat().copy(draft="Черновик 🧬").also(store::saveChat)
        val base=File(ctx.noBackupFilesDir,"lumen_local_v1/chats/${chat.id}.json")
        val old=File(base.path+".bak")
        check(base.renameTo(old))
        val recovered=checkNotNull(ChatStore(ctx).getChat(chat.id))
        check(recovered.draft==chat.draft&&!old.exists())
        val result=repo.createWorkTask("Русский","你好 文本")
        check(result==WorkspaceRepository(ctx).get(result.id))
    }
    tests["Unreadable history does not authorize reclaiming possible shared attachments"]={
        val damaged=store.newChat()
        val record=File(ctx.noBackupFilesDir,"lumen_local_v1/chats/${damaged.id}.json")
        val marker="{ unfinished fixture"
        record.writeText(marker)
        val id=newLocalId()
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest("raw".toByteArray())
            .joinToString(""){"%02x".format(it)}
        val attachment=ChatAttachment(id,"example.txt","text/plain",3L,originalPath=id,originalSha256=hash)
        val original=File(ctx.noBackupFilesDir,"lumen_local_v1/originals/$id")
        check(checkNotNull(original.parentFile).mkdirs())
        original.writeText("raw")
        val visible=store.newChat().copy(draftAttachments=listOf(attachment)).also(store::saveChat)
        check(store.listChats().any{it.id==visible.id}&&store.listChats().none{it.id==damaged.id})
        store.deleteChat(visible.id) // Only the test's known, explicit chat.
        check(original.readText()=="raw"&&record.readText()==marker)
        check(!store.removeImageIfUnreferenced(attachment)&&original.isFile)
        val project=store.newProject("Project that cannot yet be safely removed")
        val member=store.newChat(project.id)
        check(runCatching{store.deleteProject(project.id)}.isFailure)
        check(store.getProject(project.id)!=null&&store.getChat(member.id)?.projectId==project.id)
        // The orphan's unavailable scope also keeps references live; a
        // valid underlying record is still counted by the strict scan.
        check(record.delete())
        val orphan=store.newChat(project.id).copy(draftAttachments=listOf(attachment)).also(store::saveChat)
        val metadata=File(ctx.noBackupFilesDir,"lumen_local_v1/projects/${project.id}.json")
        check(metadata.renameTo(File(home,"moved-test-project.json")))
        check(store.listChats().none{it.id==orphan.id}&&store.getChat(orphan.id)?.projectId==project.id)
        check(!store.removeImageIfUnreferenced(attachment)&&original.isFile)
    }
    tests["Unreadable permanent Agent neither blocks healthy chats nor reinitializes the record"]={
        val ordinary=store.newChat()
        val profile=store.getOrCreateAgentProfile()
        val raw=File(ctx.noBackupFilesDir,"lumen_local_v1/chats/${profile.chatId}.json")
        val saved=raw.readBytes()
        val damaged="{ no Agent record yet "
        raw.writeText(damaged)
        check(store.getAgentProfile()==null&&store.listChats().any{it.id==ordinary.id})
        check(runCatching{store.getOrCreateAgentProfile()}.isFailure&&raw.readText()==damaged)
        raw.writeBytes(saved)
        check(store.getAgentProfile()==profile)
    }
    tests["A recreated Activity's history read cannot overtake the outgoing onPause save"]={
        val initial=store.newChat()
        val typed=initial.copy(draft="Последний ввод 🧬")
        val shared=try {
            Class.forName("dev.lumen.chat.ChatUiStateQueue").getField("INSTANCE").get(null) as Executor
        }catch(_:ClassNotFoundException){null}
        val oldPrivate=if(shared==null)Executors.newSingleThreadExecutor()else null
        val newPrivate=if(shared==null)Executors.newSingleThreadExecutor()else null
        val outgoing=shared?:checkNotNull(oldPrivate)
        val incoming=shared?:checkNotNull(newPrivate)
        val departed=CountDownLatch(1)
        val release=CountDownLatch(1)
        val saved=CompletableFuture<Boolean>()
        val loaded=CompletableFuture<ChatThread?>()
        try {
            outgoing.execute {
                departed.countDown()
                try {
                    check(release.await(5,TimeUnit.SECONDS))
                    saved.complete(saveDraftThroughActivityPath(store,typed))
                }catch(e:Exception){saved.completeExceptionally(e)}
            }
            check(departed.await(5,TimeUnit.SECONDS))
            incoming.execute{loaded.complete(ChatStore(ctx).getChat(initial.id))}
            // Before the fix the independent incoming queue finishes reading
            // while the outgoing disk lane is still delayed by earlier I/O.
            if(shared==null)loaded.get(5,TimeUnit.SECONDS)
            release.countDown()
            check(saved.get(5,TimeUnit.SECONDS))
            check(loaded.get(5,TimeUnit.SECONDS)?.draft==typed.draft){"Reopened chat presented an older draft"}
        }finally{
            release.countDown()
            oldPrivate?.shutdownNow()
            newPrivate?.shutdownNow()
        }
    }
    tests["Draft writer neither resets fresh pin metadata nor writes over newer history/deletion"]={
        val initial=store.newChat()
        val typed=initial.copy(draft="Typed draft")
        check(store.setChatPinned(initial.id,true)!=null)
        val file=File(ctx.noBackupFilesDir,"lumen_local_v1/chats/${initial.id}.json")
        val snapshot=org.json.JSONObject(file.readText()).put("futureMetadata","preserve")
        file.writeText(snapshot.toString())
        check(saveDraftThroughActivityPath(store,typed))
        val pinned=checkNotNull(store.getChat(initial.id))
        check(pinned.chatPinned&&pinned.draft==typed.draft){"Stale draft reset visibility metadata"}
        check(org.json.JSONObject(file.readText()).getString("futureMetadata")=="preserve")
        store.saveChat(pinned.copy(messages=listOf(ChatMessage("user","More recent"))))
        check(!saveDraftThroughActivityPath(store,typed))
        check(checkNotNull(store.getChat(initial.id)).messages.single().text=="More recent")
        store.deleteChat(initial.id)
        check(!saveDraftThroughActivityPath(store,typed)&&store.getChat(initial.id)==null)
    }
    var passed=0
    try {
        for((name,test) in tests) {
            AtomicFile.dropCommit={false}
            try{test();passed++;println("PASS: "+name)}catch(e:Exception){println("FAIL: "+name+" · "+e.message);e.printStackTrace()}
        }
        check(passed==tests.size){"$passed/${tests.size} state durability groups"}
        println("$passed/${tests.size} state durability groups")
    }finally{AtomicFile.dropCommit={false};home.deleteRecursively()}
}

/** Reflect the patched call so the same fixture also runs on the baseline
 * whose MainActivity used a whole-record save. No platform lifecycle executed. */
private fun saveDraftThroughActivityPath(store:ChatStore, value:ChatThread):Boolean{
    val patch=ChatStore::class.java.methods.singleOrNull{it.name.startsWith("saveDraftIfCurrent")}
    if(patch==null){store.saveChat(value);return true}
    return patch.invoke(store,value) as Boolean
}
