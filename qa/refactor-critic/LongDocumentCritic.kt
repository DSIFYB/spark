package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

internal class CriticDocumentResolver(private val dir:File):ContentResolver(){
    private fun file(uri:Uri)=File(dir,uri.path).canonicalFile.also{check(it.parentFile==dir.canonicalFile)}
    override fun getType(uri:Uri)=when(file(uri).extension){
        "pdf"->"application/pdf"
        "docx"->"application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        else->error("unexpected fixture format")
    }
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor=object:Cursor{
        private val source=file(uri)
        override fun moveToFirst()=true
        override fun getColumnIndex(columnName:String)=when(columnName){"_display_name"->0;"_size"->1;else->-1}
        override fun getString(columnIndex:Int)=source.name
        override fun isNull(columnIndex:Int)=false
        override fun getLong(columnIndex:Int)=source.length()
        override fun close(){}
    }
    override fun openInputStream(uri:Uri):InputStream=file(uri).inputStream()
}

internal class CriticDocumentFixture(val sources:File,val home:File){
    val context=Context(home,File(home,"cache").apply{mkdirs()},CriticDocumentResolver(sources))
    val importer=AttachmentImporter(context)
    fun import(name:String,retain:Boolean=true):ChatAttachment {
        try {return importer.importFile(Uri("content",name),retainOriginal=retain)}
        catch(e:AttachmentImportException){
            // Reveal real parser adapter blockers on a synthetic fixture only.
            val ext=name.substringAfterLast('.')
            val methodName=when(ext){"pdf"->"extractPdf";"docx"->"extractDocx";else->throw e}
            runCatching {
                val method=AttachmentImporter::class.java.getDeclaredMethod(methodName,ByteArray::class.java)
                method.isAccessible=true
                method.invoke(importer,File(sources,name).readBytes())
            }.exceptionOrNull()?.let{problem->
                if(problem is java.lang.reflect.InvocationTargetException)throw problem.targetException
            }
            throw e
        }
    }
}

fun main(args:Array<String>){
    val dir=File(args[0]);val mode=args[1]
    val home=Files.createTempDirectory("spark-late-doc-critic").toFile()
    try {
        val fixture=CriticDocumentFixture(dir,home)
        val pdf=fixture.import("manual.pdf")
        val docx=fixture.import("manual.docx")
        val store=ChatStore(fixture.context)
        val chat=store.newChat().copy(messages=listOf(ChatMessage("user","Учебные материалы",attachments=listOf(pdf,docx))))
        store.saveChat(chat)
        val files=checkNotNull(ChatStore(fixture.context).getChat(chat.id)).messages.single().attachments
        check(files.size==2)
        for((i,source) in files.withIndex()){
            check(fixture.importer.hasOriginal(source))
            check(fixture.importer.loadOriginal(source).contentEquals(File(dir,listOf("manual.pdf","manual.docx")[i]).readBytes()))
        }
        if(mode=="baseline"){
            check(pdf.truncated&&docx.truncated)
            check("TARGET_LAB07_P061_QUARTZ" !in pdf.text&&"TARGET_LATE_P114_IRIDIUM" !in pdf.text)
            check("TARGET_LAB07_SECTION061_QUARTZ" !in docx.text&&"TARGET_LATE_SECTION114_IRIDIUM" !in docx.text)
            val request=ContextBuilder.build(chat.messages+ChatMessage("assistant","Файл принят.")+
                ChatMessage("user","Лабораторная работа 7: реши по документу."),ChatSettings(model="fixture",contextTokens=1_000_000))
            check(request.messages.none{it.text.contains("TARGET_LAB07_P061_QUARTZ")||it.text.contains("TARGET_LAB07_SECTION061_QUARTZ")})
            println("BASELINE DEFECT REPRODUCED: real PDF/DOCX importer has original bytes, but 1M context cannot access lab7/p61 or p114 beyond retained preview.")
            println("Observed prefix lengths: PDF ${pdf.text.length} DOCX ${docx.text.length}.")
            return
        }
        // CANDIDATE_RETRIEVAL
        error("Candidate document retrieval fixture not yet configured")
    } finally {home.deleteRecursively()}
}
