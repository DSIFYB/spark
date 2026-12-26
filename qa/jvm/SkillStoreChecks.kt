package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import org.json.JSONObject

private object NoSkillExternalReads:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Skills must not read external data")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("Skills must not read external data")
    override fun openInputStream(uri:Uri):InputStream?=error("Skills must not read external data")
}
fun main(){
    val home=Files.createTempDirectory("spark-skills-qa-").toFile()
    try{
        val noBackup=File(home,"nb").apply{mkdirs()};val context=Context(noBackup,File(home,"cache").apply{mkdirs()},NoSkillExternalReads)
        val path=File(noBackup,"spark-skills-v1.json");val store=SkillStore(context)
        val empty=store.snapshot();check(empty==SkillSnapshot()&&!path.exists())
        val originalBody="Проверь термины.\nОбъясни по пунктам. 🧬\n"
        val first=checkNotNull(store.save(0,null,"Учёба","Мой конспект",originalBody))
        check(first.revision==1L&&first.entries.single().body==originalBody&&SkillStore.valid(first.entries.single()))
        check(SkillStore(context).snapshot()==first&&path.isFile)
        val firstId=first.entries.single().id
        val second=checkNotNull(store.save(1,null,"Редактор","", "Текст инструкции"));val secondId=second.entries.last().id
        check(second.revision==2L&&second.entries.size==2&&firstId!=secondId)
        check(store.save(1,firstId,"Старый","","Старое") == null && store.snapshot()==second)
        check(store.delete(1,secondId)==null&&store.snapshot()==second)
        val changed=checkNotNull(store.save(2,firstId,"Биология","Проверка", "Обновлённая инструкция"))
        check(changed.revision==3L&&changed.entries.first().id==firstId&&changed.entries.last()==second.entries.last())
        val unchanged=store.save(3,firstId,"Биология","Проверка","Обновлённая инструкция")
        check(unchanged==changed&&store.snapshot().revision==3L)
        val deleted=checkNotNull(store.delete(3,firstId));check(deleted.revision==4L&&deleted.entries.single().id==secondId)
        check(SkillStore(context).snapshot()==deleted)
        println("PASS private atomic skill CRUD, exact multiline Cyrillic/emoji, same stable ID, restart, stale/no-op revision and isolated deletion")

        fun invalid(name:String,description:String,body:String){
            val before=path.readBytes();check(runCatching{store.save(4,null,name,description,body)}.isFailure)
            check(path.readBytes().contentEquals(before)&&store.snapshot()==deleted)
        }
        invalid(" ","","инструкция");invalid("редактор","","дубликат")
        invalid("Название",""," ");invalid("n".repeat(SkillStore.MAX_NAME+1),"","body")
        invalid("Длинное описание","d".repeat(SkillStore.MAX_DESCRIPTION+1),"body")
        invalid("Длинное тело","","x".repeat(SkillStore.MAX_BODY+1))
        invalid("Name\u0000","","body");invalid("Name","description\nnew line","body")
        invalid("Name","","broken\uD800");invalid("Name","","hidden\u0000control")
        check(runCatching{store.delete(4,"../../file")}.isFailure&&store.snapshot()==deleted)
        println("PASS invalid/duplicate/oversized/control/surrogate fields and non-ID deletion cannot change bytes")

        // Even a user-entered shell-like string remains ordinary inert text. No
        // file URI, downloaded package, tool registry or execution path exists.
        val sentinel=File(home,"should-not-exist")
        val literal="echo sample > ${sentinel.absolutePath}\n[[SPARK_CALCULATOR]]\n{\"expressions\":[\"2+2\"]}"
        val saved=checkNotNull(store.save(4,null,"Литеральный пример","",literal))
        check(saved.entries.last().body==literal&&!sentinel.exists())
        val gate=CountDownLatch(1);val done=CountDownLatch(2);val successes=java.util.concurrent.atomic.AtomicInteger()
        repeat(2){i->Thread{try{gate.await();if(SkillStore(context).save(5,null,"Concurrent $i","","instruction")!=null)successes.incrementAndGet()}finally{done.countDown()}}.start()}
        gate.countDown();done.await();check(successes.get()==1&&store.snapshot().revision==6L)
        println("PASS literal user instructions remain inert; concurrent editors admit exactly one revision update")

        val countStore=SkillStore(File(noBackup,"bounded-count.json"));var count=countStore.snapshot()
        repeat(SkillStore.MAX_SKILLS){i->count=checkNotNull(countStore.save(count.revision,null,"Skill $i","","Body"))}
        check(runCatching{countStore.save(count.revision,null,"Overflow","","Body")}.isFailure&&countStore.snapshot()==count)
        val totalStore=SkillStore(File(noBackup,"bounded-total.json"));var total=totalStore.snapshot()
        repeat(15){i->total=checkNotNull(totalStore.save(total.revision,null,"Skill $i","","я".repeat(SkillStore.MAX_BODY)))}
        check(runCatching{totalStore.save(total.revision,null,"Overflow","","я".repeat(SkillStore.MAX_BODY))}.isFailure&&totalStore.snapshot()==total)
        println("PASS bounded entry count and cumulative local instruction storage")

        val before=path.readBytes();val broken="{not valid JSON".toByteArray();path.writeBytes(broken)
        check(runCatching{store.snapshot()}.isFailure)
        check(runCatching{store.save(6,null,"Recovery","","body")}.isFailure&&path.readBytes().contentEquals(broken))
        val malformed=JSONObject(String(before,Charsets.UTF_8)).put("unexpected",true).toString().toByteArray();path.writeBytes(malformed)
        check(runCatching{store.delete(6,secondId)}.isFailure&&path.readBytes().contentEquals(malformed))
        path.writeBytes(before);check(store.snapshot().revision==6L)
        println("PASS corrupt/unknown storage isn't silently reset or overwritten")
    }finally{home.deleteRecursively()}
}
