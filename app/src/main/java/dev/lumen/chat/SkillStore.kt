package dev.lumen.chat

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID

/** Local, explicitly user-authored instruction templates. Never executable code. */
data class SparkSkill(val id:String,val name:String,val description:String,val body:String)
internal data class SkillSnapshot(val revision:Long=0,val entries:List<SparkSkill> = emptyList())
internal data class SkillSelection(val chatId:String,val skill:SparkSkill)

/** Single app-private atomically replaced file. Revisions prevent a stale editor
 * overwriting another edit. Failed/corrupt reads never become an empty overwrite. */
internal class SkillStore(private val base:File) {
    constructor(context:Context):this(File(context.applicationContext.noBackupFilesDir,"spark-skills-v1.json"))
    companion object {
        const val MAX_SKILLS=32
        const val MAX_NAME=60
        const val MAX_DESCRIPTION=200
        const val MAX_BODY=6000
        const val MAX_TOTAL=96_000
        private const val MAX_FILE_BYTES=640_000
        private val lock=Any()
        private val idPattern=Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        fun validId(id:String)=idPattern.matches(id)
        private fun validText(text:String,max:Int,multiline:Boolean):Boolean {
            if(text.length>max)return false
            var i=0
            while(i<text.length){
                val c=text[i++]
                if(c.isISOControl()&&(!multiline||c !in "\r\n\t"))return false
                if(c.isLowSurrogate())return false
                if(c.isHighSurrogate()&&(i==text.length||!text[i++].isLowSurrogate()))return false
            }
            return true
        }
        fun valid(skill:SparkSkill):Boolean=validId(skill.id)&&skill.name.isNotBlank()&&skill.name==skill.name.trim()&&
            validText(skill.name,MAX_NAME,false)&&validText(skill.description,MAX_DESCRIPTION,false)&&
            skill.body.isNotBlank()&&validText(skill.body,MAX_BODY,true)
        private fun validLibrary(entries:List<SparkSkill>)=entries.size<=MAX_SKILLS&&entries.all(::valid)&&
            entries.map{it.id}.distinct().size==entries.size&&
            entries.map{it.name.lowercase(java.util.Locale.ROOT)}.distinct().size==entries.size&&
            entries.sumOf{it.name.length+it.description.length+it.body.length}<=MAX_TOTAL
    }
    private val atomic=AtomicFile(base)

    private fun read():SkillSnapshot {
        val backup=File(base.path+".bak")
        if(!base.exists()&&!backup.exists())return SkillSnapshot()
        check(base.length()<=MAX_FILE_BYTES.toLong()&&backup.length()<=MAX_FILE_BYTES.toLong()){ "Слишком большой файл навыков" }
        val bytes=atomic.readFully();check(bytes.isNotEmpty()&&bytes.size<=MAX_FILE_BYTES)
        val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        val root=JSONObject(text)
        check(root.keys().asSequence().toSet()==setOf("version","revision","entries")&&root.opt("version")==1)
        val number=root.opt("revision")
        val revision=when(number){is Int->number.toLong();is Long->number;else->error("Некорректная версия навыков")}
        check(revision in 1 until Long.MAX_VALUE)
        val array=root.getJSONArray("entries");check(array.length()<=MAX_SKILLS)
        val entries=List(array.length()){i->
            val row=array.getJSONObject(i)
            check(row.keys().asSequence().toSet()==setOf("id","name","description","body"))
            fun value(key:String)=row.opt(key) as? String?:error("Некорректный навык")
            SparkSkill(value("id"),value("name"),value("description"),value("body"))
        }
        check(validLibrary(entries));return SkillSnapshot(revision,entries)
    }
    fun snapshot():SkillSnapshot=synchronized(lock){read()}

    private fun write(next:SkillSnapshot):SkillSnapshot {
        require(validLibrary(next.entries)&&next.revision in 1 until Long.MAX_VALUE)
        val rows=JSONArray(next.entries.map{JSONObject().put("id",it.id).put("name",it.name)
            .put("description",it.description).put("body",it.body)})
        val data=JSONObject().put("version",1).put("revision",next.revision).put("entries",rows).toString().toByteArray(Charsets.UTF_8)
        require(data.size<=MAX_FILE_BYTES)
        val stream=atomic.startWrite()
        try{stream.write(data);atomic.finishWrite(stream)}catch(e:Exception){atomic.failWrite(stream);throw e}
        check(read()==next){"Не удалось подтвердить сохранение навыков"}
        return next
    }

    /** Returns null on stale revision; input validation never mutates disk. */
    fun save(expectedRevision:Long,id:String?,name:String,description:String,body:String):SkillSnapshot?=synchronized(lock){
        val old=read();if(old.revision!=expectedRevision)return@synchronized null
        val chosen=id?:UUID.randomUUID().toString()
        require(id==null||old.entries.any{it.id==id}){"Навык не найден"}
        val item=SparkSkill(chosen,name.trim(),description.trim(),body)
        require(valid(item)){"Проверь название, описание и инструкцию"}
        val entries=if(id==null)old.entries+item else old.entries.map{if(it.id==id)item else it}
        require(validLibrary(entries)){"Такое название уже есть или достигнут лимит навыков"}
        if(entries==old.entries)return@synchronized old
        write(SkillSnapshot(old.revision+1,entries))
    }
    fun delete(expectedRevision:Long,id:String):SkillSnapshot?=synchronized(lock){
        val old=read();if(old.revision!=expectedRevision)return@synchronized null
        require(validId(id)&&old.entries.any{it.id==id}){"Навык не найден"}
        write(SkillSnapshot(old.revision+1,old.entries.filterNot{it.id==id}))
    }
}
