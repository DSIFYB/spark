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
        check(revision(workspace.list())==expected)
        return buffer.toByteArray()
    }

    private val request=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:собери(?:те)?|создай(?:те)?|сделай(?:те)?|предоставь(?:те)?|пришли|выдай|экспортируй|build|create|deliver|export|provide)\s+""")
    private val format=Regex("""(?iu)\b(apk|zip)\b""")
    private val source=Regex("""(?iu)(?:(?<![\p{L}\p{N}_])(?:из|для|про|о|без|from|about|without|read|extract|чтения|распаковки|анализа|формата)\s+(?:этого\s+)?|[\w-]\.)$""")
    private val negative=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:не|как|how to|don't|do not)\s+$""")

    fun unsupportedDelivery(prompt:String):String? {
        var zip=false
        for(verb in request.findAll(prompt).take(32)){
            if(negative.containsMatchIn(prompt.take(verb.range.first))||ChatArtifactIntent.isInsideQuote(prompt,verb.range.first))continue
            val start=verb.range.last+1
            val tail=prompt.substring(start,minOf(start+320,prompt.length)).takeWhile{it !in ".!?;\n"}
            for(hit in format.findAll(tail)){
                val prefix=tail.take(hit.range.first)
                if(source.containsMatchIn(prefix)||ChatArtifactIntent.isInsideQuote(prompt,start+hit.range.first))continue
                if(hit.value.equals("apk",true))return apkMessage
                zip=true
            }
        }
        return if(zip)"ZIP не создан автоматически. Проверь файлы и выбери «Сохранить исходники в ZIP» в рабочей папке." else null
    }
    private const val apkMessage=
            "APK не собран. В Work нет Android SDK и Gradle. Проверь исходники в рабочей папке и экспортируй их в ZIP для внешней сборки."
    fun guidance(prompt:String)=if(unsupportedDelivery(prompt)==null)"" else
        "\nNo Gradle, SDK or archive tool on device. Write and verify all requested sources before finishing. For Android include settings, root and app builds, manifest, activity and resources. Report missing files. ZIP export is manual, APK needs an external build."
}
