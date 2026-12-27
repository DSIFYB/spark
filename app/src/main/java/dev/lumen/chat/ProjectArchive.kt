package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Manual export only. A picker result is valid for one exact workspace snapshot. */
internal object ProjectArchive {
    fun revision(files:List<CodingWorkspace.FileInfo>):String =
        CodingWorkspace.sha256(files.sortedBy{it.path}.joinToString("\n"){it.sha256+" "+it.path}.toByteArray())

    fun create(workspace:CodingWorkspace,expected:String):ByteArray {
        val files=workspace.list()
        require(files.isNotEmpty() && revision(files)==expected)
        val buffer=ByteArrayOutputStream()
        ZipOutputStream(buffer).use{zip->
            for(file in files){
                require(CodingWorkspace.validRelativePath(file.path))
                val bytes=workspace.readBytes(file.path)
                check(CodingWorkspace.sha256(bytes)==file.sha256)
                zip.putNextEntry(ZipEntry(file.path).apply{time=0L})
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val result=buffer.toByteArray()
        verify(result,files)
        check(revision(workspace.list())==expected)
        return result
    }

    fun verify(bytes:ByteArray,files:List<CodingWorkspace.FileInfo>){
        // ZipInputStream alone accepts an archive truncated after the local records.
        // Our writer uses a single disk, UTF-8 filenames and no archive comment.
        val end=bytes.size-22
        val buf=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        fun u16(at:Int)=buf.getShort(at).toInt() and 65535
        check(end>=0 && buf.getInt(end)==0x06054b50 && buf.getInt(end+4)==0 && u16(end+20)==0)
        check(u16(end+8)==files.size && u16(end+10)==files.size)
        var at=buf.getInt(end+16)
        check(at in 0..end && buf.getInt(end+12)==end-at)
        val block=ByteArray(8192)
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        java.util.zip.ZipInputStream(bytes.inputStream()).use{input->
            for(file in files){
                check(at<=end-46 && buf.getInt(at)==0x02014b50)
                val size=u16(at+28)
                val next=at+46+size+u16(at+30)+u16(at+32)
                check(next<=end && String(bytes,at+46,size,Charsets.UTF_8)==file.path)
                val local=buf.getInt(at+42)
                check(local>=0 && local<=at-30 && buf.getInt(local)==0x04034b50)
                check(u16(local+26)==size && local+30+size<=at && String(bytes,local+30,size,Charsets.UTF_8)==file.path)
                val entry=checkNotNull(input.nextEntry)
                check(entry.name==file.path)
                var count=0
                while(true){
                    val n=input.read(block)
                    if(n<0)break
                    count+=n
                    check(count<=file.sizeBytes)
                    digest.update(block,0,n)
                }
                check(count==file.sizeBytes && CodingWorkspace.hexDigest(digest.digest())==file.sha256)
                check(buf.getInt(at+24)==count && buf.getInt(at+16)==entry.crc.toInt() &&
                    buf.getInt(at+20)==entry.compressedSize.toInt() && u16(at+10)==entry.method)
                at=next
            }
            check(at==end && input.nextEntry==null)
        }
    }

    private val request=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:собери(?:те)?|создай(?:те)?|сделай(?:те)?|предоставь(?:те)?|пришли|выдай|экспортируй|сгенериру(?:й|йте)|подготовь(?:те)?|сохрани(?:те)?|упакуй(?:те)?|запакуй(?:те)?|сформиру(?:й|йте)|отправь(?:те)?|build|create|deliver|export|provide|generate|make|save|send|assemble|package|prepare)\s+""")
    private val format=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(apk|zip)(?![\p{L}\p{M}\p{N}_])""")
    private val source=Regex("""(?iu)(?:(?<![\p{L}\p{N}_])(?:из|для|про|о|без|from|about|without|read|extract|чтения|распаковки|анализа|формата)\s+(?:этого\s+)?|[\w-]\.)$""")
    private val negative=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:не|как|how to|don't|do not)\s+$""")

    private enum class Delivery { APK, ZIP }
    private data class Directive(val offset:Int,val format:Delivery,val required:Boolean)
    private val withdrawBefore=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:не(?:\s+(?:надо|нужно|нужен|нужна|требуется|собира(?:й|йте|ть)|созда(?:вай|вайте|вать|й|йте)|дела(?:й|йте|ть)|предоставля(?:й|йте|ть)|экспортиру(?:й|йте|вать)|генериру(?:й|йте|вать)|сгенериру(?:й|йте|вать)|подготовь(?:те)?|готовь(?:те)?|сохраня(?:й|йте|ть)|сохрани(?:те)?|упаковыва(?:й|йте|ть)|упакуй(?:те)?|отправля(?:й|йте|ть)|отправь(?:те)?))?|без|no|without|do not(?:\s+(?:build|create|deliver|export|provide|generate|make|save|send|assemble|package|prepare))?|don't(?:\s+(?:build|create|deliver|export|provide|generate|make|save|send|assemble|package|prepare))?)\s+((?:apk|zip)(?:(?:\s*[,]\s*|\s+(?:и|and)\s+)(?:apk|zip))*)(?![\p{L}\p{M}\p{N}_])""")
    private val withdrawAfter=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(apk|zip)\s+(?:не\s+(?:нужен|нужна|нужно|надо|требуется)|not\s+(?:needed|required))(?![\p{L}\p{M}\p{N}_])""")
    private val sourcesOnly=Regex("""(?iu)(?:^|[,;.!])\s*(?:только исходники|только исходный код|source files only|only source files)[.!]?\s*$""")
    private fun directives(prompt:String):List<Directive> {
        fun kind(s:String)=if(s.equals("apk",true))Delivery.APK else Delivery.ZIP
        val result=ArrayList<Directive>()
        val sourceClause=sourcesOnly.find(prompt)?.takeUnless{ChatArtifactIntent.isInsideQuote(prompt,it.range.first)}
        for(verb in request.findAll(prompt).take(32)){
            if(negative.containsMatchIn(prompt.take(verb.range.first))||ChatArtifactIntent.isInsideQuote(prompt,verb.range.first))continue
            val start=verb.range.last+1
            val tail=prompt.substring(start,minOf(start+320,prompt.length)).takeWhile{it !in ".!?;\n"}
            for(hit in format.findAll(tail)){
                val prefix=tail.take(hit.range.first)
                val offset=start+hit.range.first
                if(source.containsMatchIn(prefix)||ChatArtifactIntent.isInsideQuote(prompt,offset))continue
                result.add(Directive(offset,kind(hit.value),true))
            }
        }
        for(cancel in withdrawBefore.findAll(prompt).take(32)){
            val group=cancel.groups[1]?:continue
            if(ChatArtifactIntent.isInsideQuote(prompt,cancel.range.first))continue
            for(hit in format.findAll(group.value)){
                val offset=group.range.first+hit.range.first
                if(!ChatArtifactIntent.isInsideQuote(prompt,offset))result.add(Directive(offset,kind(hit.value),false))
            }
        }
        for(cancel in withdrawAfter.findAll(prompt).take(32)){
            val group=cancel.groups[1]?:continue
            if(!ChatArtifactIntent.isInsideQuote(prompt,group.range.first))result.add(Directive(group.range.first,kind(group.value),false))
        }
        if(sourceClause!=null)for(item in Delivery.entries)result.add(Directive(sourceClause.range.first,item,false))
        return result.sortedWith(compareBy<Directive>{it.offset}.thenByDescending{it.required})
    }
    /** Later explicit withdrawals supersede only the matching requested format.
     * Ordinary addenda and quoted/inspection examples cannot cancel a request. */
    fun unsupportedDelivery(prompts:List<String>):String? {
        val required=linkedSetOf<Delivery>()
        for(prompt in prompts)for(d in directives(prompt)){
            if(d.required)required.add(d.format)else required.remove(d.format)
        }
        return when{
            Delivery.APK in required->apkMessage
            Delivery.ZIP in required->"ZIP не создан автоматически. Проверь файлы и выбери «Сохранить исходники в ZIP» в рабочей папке."
            else->null
        }
    }
    fun unsupportedDelivery(prompt:String):String?=unsupportedDelivery(listOf(prompt))
    private const val apkMessage=
            "APK не собран. В Work нет Android SDK и Gradle. Проверь исходники в рабочей папке и экспортируй их в ZIP для внешней сборки."
    fun guidance(prompts:List<String>)=if(unsupportedDelivery(prompts)==null)"" else
        "\nNo Gradle, SDK or archive tool on device. Write and verify all requested sources before finishing. For Android include settings, root and app builds, manifest, activity and resources. Report missing files. ZIP export is manual, APK needs an external build."
}
