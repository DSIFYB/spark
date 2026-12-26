package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import org.json.JSONObject

/** Synthetic disposable host context. The URI resolver exposes only explicitly registered files. */
internal class SmokeHost(val root:File=Files.createTempDirectory("spark-smoke").toFile(),
                         private val quickJsWorker:File?=null):AutoCloseable {
    private val files=linkedMapOf<String,Pair<File,String>>()
    private val resolver=object:ContentResolver(){
        override fun getType(uri:Uri):String=files.getValue(uri.path).second
        override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor {
            val file=files.getValue(uri.path).first
            return object:Cursor {
                override fun moveToFirst()=true
                override fun getColumnIndex(columnName:String)=when(columnName){"_display_name"->0;"_size"->1;else->-1}
                override fun getString(columnIndex:Int)=file.name
                override fun isNull(columnIndex:Int)=false
                override fun getLong(columnIndex:Int)=file.length()
                override fun close(){}
            }
        }
        override fun openInputStream(uri:Uri):InputStream=files.getValue(uri.path).first.inputStream()
    }
    val ctx=Context(File(root,"nb").apply{mkdirs()},File(root,"cache").apply{mkdirs()},resolver)
    val store=ChatStore(ctx)
    val repo=WorkspaceRepository(ctx)
    private val importer=AttachmentImporter(ctx)
    private val reader=DocumentAccess(ctx)
    val documentBackend=DocumentToolProtocol.Backend(reader::describe,reader::read,reader::search)
    fun create(draft:ChatArtifactReply.Draft)=ChatArtifact.create(ctx,draft)
    fun materialize(record:ChatArtifactDescriptor):File {
        val file=ChatArtifact.materialize(ctx,record).file
        check(file.isFile && file.length()==record.sizeBytes)
        check(MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it.toInt()and 255)}==record.fileSha256)
        if(record.format=="docx") ZipFile(file).use{zip->check(zip.getEntry("word/document.xml")!=null)}
        if(record.format=="csv") check(file.readText()==record.content)
        return file
    }
    fun imported(file:File,mime:String):ChatAttachment {
        val path="attachment-"+files.size
        files[path]=file to mime
        return importer.importFile(Uri("content",path),retainOriginal=true).also{
            check(importer.loadOriginal(it).contentEquals(file.readBytes()))
        }
    }

    /** The true Work terminal parser chooses the command and source in the app workspace.
     * The subprocess executes only native Spark QuickJS core, not a bash/Node/qjs-libc shell.
     * Host Android/JNI/service isolation is not modeled. */
    fun qjs(source:String):CodingTerminal.Result {
        val worker=checkNotNull(quickJsWorker){"No host QuickJS worker configured"}
        val bytes=source.toByteArray(Charsets.UTF_8)
        if(bytes.size>NativeQuickJs.MAX_SOURCE_BYTES)return CodingTerminal.Result(exitCode=2,stderr="Script exceeds 24 KiB.\n")
        val proc=ProcessBuilder(worker.absolutePath).directory(root).start()
        try {
            proc.outputStream.use{it.write(bytes)}
            val packet=proc.inputStream.use{it.readNBytes(8200)}
            check(proc.waitFor(3,TimeUnit.SECONDS)&&proc.exitValue()==0)
            check(packet.size in 6..8198)
            fun int(i:Int)=packet[i].toInt() and 255
            val out=int(2)*256+int(3)
            val err=int(4)*256+int(5)
            check(6+out+err==packet.size)
            return CodingTerminal.Result(packet.copyOfRange(6,6+out).toString(Charsets.UTF_8),
                packet.copyOfRange(6+out,packet.size).toString(Charsets.UTF_8),int(0),int(1)!=0)
        }finally{if(proc.isAlive)proc.destroyForcibly()}
    }
    fun coding(task:WorkTask,call:CodingToolProtocol.Call,api:ApiCall):CodingToolProtocol.Result {
        val scope=checkNotNull(repo.openCodingWorkspace(task.id))
        return when(call){
            is CodingToolProtocol.Call.Terminal->{
                val (ran,proof)=CodingTerminal.runWithEvidence(scope,call.command,::qjs,api::check)
                val data=JSONObject().put("stdout",ran.stdout).put("stderr",ran.stderr).put("exitCode",ran.exitCode).put("truncated",ran.truncated)
                proof?.let{data.put("path",it.path).put("sha256",it.sha256)}
                CodingToolProtocol.Result(ran.exitCode==0,"host terminal",data.toString())
            }
            else->CodingToolProtocol.execute(scope,call,api::check)
        }
    }
    override fun close(){root.deleteRecursively()}
}
