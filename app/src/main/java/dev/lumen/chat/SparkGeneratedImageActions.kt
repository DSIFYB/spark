package dev.lumen.chat

import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Semaphore

internal object SparkGeneratedImageActions {
    private const val MIME="image/png"
    private const val NAME="Spark-image.png"
    private val tickets=SparkImageShareTickets(SystemClock::elapsedRealtime)

    fun storedReceipt(context:Context,target:SparkImageTarget):GeneratedChatImage? =
        target.receipt(ChatStore(context.applicationContext).getChat(target.owner))

    fun saveIntent()=Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE);type=MIME;putExtra(Intent.EXTRA_TITLE,NAME)
    }

    /** Caller owns a current, explicit SAF result; verify the exact original on IO. */
    fun save(context:Context,target:SparkImageTarget,destination:Uri) {
        require(destination.scheme=="content")
        val receipt=checkNotNull(storedReceipt(context,target))
        val bytes=GeneratedImageStore(context).load(receipt)
        check(storedReceipt(context,target)==receipt)
        ExportStaging.writeVerifiedBytes(bytes,openDestination={context.contentResolver.openOutputStream(destination,"wt")},
            readDestination={context.contentResolver.openInputStream(destination)})
    }

    /** Issue only from the foreground Share button, after checking ownership on IO. */
    fun shareIntent(context:Context,target:SparkImageTarget,receipt:GeneratedChatImage):Intent {
        require(target.imageId==receipt.id&&target.hash==receipt.sha256)
        val uri=Uri.Builder().scheme("content").authority(authority(context))
            .appendPath("png").appendPath(tickets.issue(target,receipt.sizeBytes)).build()
        return Intent(Intent.ACTION_SEND).apply {
            type=MIME
            putExtra(Intent.EXTRA_STREAM,uri)
            clipData=ClipData.newRawUri(NAME,uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun authority(context:Context)=context.packageName+".image-share"
    fun ticket(context:Context,uri:Uri,claim:Boolean=false):SparkImageShareTickets.Ticket? {
        if(uri.scheme!="content"||uri.authority!=authority(context)||uri.query!=null||uri.fragment!=null)return null
        val paths=uri.pathSegments
        if(paths.size!=2||paths[0]!="png"||!validLocalId(paths[1])||
            uri.encodedPath!="/png/"+paths[1])return null
        return tickets.find(paths[1],claim)
    }
}

/** Android grants access to one URI from the chooser, not any chat directory.
 * The open descriptor points to a verified, immediately unlinked temporary copy.
 * A seekable descriptor works with recipients that cannot consume a pipe. */
class SparkImageShareProvider:ContentProvider() {
    private val reads=Semaphore(2)
    override fun onCreate():Boolean=true
    override fun getType(uri:Uri):String?=context?.let{SparkGeneratedImageActions.ticket(it,uri)}?.let{"image/png"}
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor? {
        val app=context?:return null
        if(selection!=null||selectionArgs!=null||sortOrder!=null)return null
        val ticket=SparkGeneratedImageActions.ticket(app,uri)?:return null
        val columns=projection?.takeIf{it.size<=16}?.map{it}?.toTypedArray()
            ?:arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        return MatrixCursor(columns,1).apply{
            addRow(columns.map{when(it){OpenableColumns.DISPLAY_NAME->"Spark-image.png";OpenableColumns.SIZE->ticket.bytes;else->null}}.toTypedArray())
        }
    }
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        val app=context?.applicationContext?:throw FileNotFoundException("Image unavailable")
        if(mode!="r"||!reads.tryAcquire())throw FileNotFoundException("Image unavailable")
        try {
            val ticket=SparkGeneratedImageActions.ticket(app,uri,claim=true)?:throw FileNotFoundException("Image unavailable")
            val receipt=SparkGeneratedImageActions.storedReceipt(app,ticket.target)
                ?.takeIf{it.sizeBytes==ticket.bytes}?:throw FileNotFoundException("Image unavailable")
            val bytes=GeneratedImageStore(app).load(receipt)
            val root=File(app.cacheDir,"spark-image-share")
            if(!root.isDirectory&&!root.mkdirs()&&!root.isDirectory)throw FileNotFoundException()
            // Interrupted past processes may leave a temporary file before open/unlink.
            val cutoff=System.currentTimeMillis()-10*60_000L
            root.listFiles()?.filter{it.name.startsWith("spark-png-")&&it.lastModified()<cutoff}
                ?.forEach{it.delete()}
            val temp=File.createTempFile("spark-png-",".tmp",root)
            try {
                temp.outputStream().use{it.write(bytes)}
                if(SparkGeneratedImageActions.ticket(app,uri)!=ticket||
                    SparkGeneratedImageActions.storedReceipt(app,ticket.target)!=receipt)throw FileNotFoundException()
                val descriptor=ParcelFileDescriptor.open(temp,ParcelFileDescriptor.MODE_READ_ONLY)
                if(!temp.delete()){descriptor.close();throw FileNotFoundException()}
                return descriptor
            }finally{temp.delete()}
        }catch(_:Exception){throw FileNotFoundException("Image unavailable")}
        finally{reads.release()}
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri?=throw UnsupportedOperationException()
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException()
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException()
}
