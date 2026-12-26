package dev.lumen.chat

import kotlin.math.min
import kotlin.math.roundToInt

/** Geometry in pixels. Do not independently clamp the axes of a picture card. */
internal object SparkImagePresentation {
    data class Size(val width:Int,val height:Int) {
        val longEdge:Int get()=maxOf(width,height)
    }
    fun fit(width:Int,height:Int,maxWidth:Int,maxHeight:Int):Size {
        require(width>0&&height>0&&maxWidth>0&&maxHeight>0)
        val factor=min(maxWidth.toDouble()/width,maxHeight.toDouble()/height)
        return Size((width*factor).roundToInt().coerceIn(1,maxWidth),
            (height*factor).roundToInt().coerceIn(1,maxHeight))
    }
    /** Largest power-of-two sample still at display size when budget permits.
     * Pixel budget also ensures one bitmap fits the 6 MiB inline cache. */
    fun thumbnailSample(width:Int,height:Int,displayEdge:Int):Int {
        require(width in 1..2048&&height in 1..2048&&displayEdge>0)
        val longEdge=maxOf(width,height)
        val target=displayEdge.coerceAtMost(1024)
        var sample=1
        while(longEdge/sample/2>=target)sample*=2
        fun samplePixels()=(width+sample-1)/sample*((height+sample-1)/sample)
        while(samplePixels()>1_100_000)sample*=2
        return sample
    }
}

internal data class SparkImageViewport(val scale:Float=1f,val x:Float=0f,val y:Float=0f) {
    fun pinch(factor:Float,focusX:Float,focusY:Float,moveX:Float,moveY:Float,
              fitted:SparkImagePresentation.Size,screen:SparkImagePresentation.Size):SparkImageViewport {
        if(factor<=0f||!factor.isFinite()||!focusX.isFinite()||!focusY.isFinite()||
            !moveX.isFinite()||!moveY.isFinite())return this
        val newScale=(scale*factor).coerceIn(1f,5f)
        if(newScale==1f)return SparkImageViewport()
        val relative=newScale/scale
        return SparkImageViewport(newScale,focusX+(x-focusX)*relative+moveX,
            focusY+(y-focusY)*relative+moveY).contained(fitted,screen)
    }
    fun pan(dx:Float,dy:Float,fitted:SparkImagePresentation.Size,screen:SparkImagePresentation.Size)=
        if(dx.isFinite()&&dy.isFinite())copy(x=x+dx,y=y+dy).contained(fitted,screen)else this

    fun contained(fitted:SparkImagePresentation.Size,screen:SparkImagePresentation.Size):SparkImageViewport {
        if(scale==1f)return SparkImageViewport()
        val bx=((fitted.width*scale-screen.width)/2f).coerceAtLeast(0f)
        val by=((fitted.height*scale-screen.height)/2f).coerceAtLeast(0f)
        return copy(x=x.coerceIn(-bx,bx),y=y.coerceIn(-by,by))
    }
}

/** Plain local references only: no intent extras for files, bytes or full history. */
internal data class SparkImageTarget(val owner:String,val messageId:String,val imageId:String,val hash:String) {
    fun values()=arrayOf(owner,messageId,imageId,hash)
    fun receipt(chat:ChatThread?):GeneratedChatImage? =
        chat?.takeIf{it.id==owner&&!it.temporary}?.messages
            ?.singleOrNull{it.id==messageId&&it.role=="assistant"&&!it.imageReceiptUnavailable}
            ?.generatedImage?.let(::validatedGeneratedImage)?.takeIf{it.id==imageId&&it.sha256==hash}

    companion object {
        fun of(owner:String,messageId:String,receipt:GeneratedChatImage)=
            parse(arrayOf(owner,messageId,receipt.id,receipt.sha256))
        fun parse(fields:Array<String>?):SparkImageTarget? {
            if(fields==null||fields.size!=4||!fields.take(3).all(::validLocalId)||
                fields[3].length!=64||!fields[3].all{it in '0'..'9'||it in 'a'..'f'})return null
            return SparkImageTarget(fields[0],fields[1],fields[2],fields[3])
        }
    }
}

/** URI tickets are short-lived and process-local; they don't change persisted chat state. */
internal class SparkImageShareTickets(private val clock:()->Long) {
    data class Ticket(val target:SparkImageTarget,val bytes:Int)
    private data class Entry(val value:Ticket,val expires:Long,var opens:Int=4)
    private val entries=LinkedHashMap<String,Entry>()

    @Synchronized fun issue(target:SparkImageTarget,bytes:Int):String {
        require(bytes in 45..SparkImagePng.MAX_BYTES)
        val now=clock()
        entries.entries.removeAll{it.value.expires<=now}
        while(entries.size>=8)entries.remove(entries.keys.first())
        val token=newLocalId()
        entries[token]=Entry(Ticket(target,bytes),now+5*60_000L)
        return token
    }
    @Synchronized fun find(token:String?,claim:Boolean=false):Ticket? {
        val entry=entries[token]?:return null
        if(entry.expires<=clock()){entries.remove(token);return null}
        if(claim){
            if(entry.opens<=0)return null
            entry.opens--
        }
        return entry.value
    }
}
