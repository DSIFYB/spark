package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

fun main(args:Array<String>){
    val body="Строка.\n".repeat(15000).toByteArray()
    val file=CodingWorkspace.FileInfo("src/пример.txt",body.size,CodingWorkspace.sha256(body))
    val buffer=ByteArrayOutputStream()
    ZipOutputStream(buffer).use{
        it.putNextEntry(ZipEntry(file.path))
        it.write(body)
        it.closeEntry()
    }
    val raw=buffer.toByteArray()
    ProjectArchive.verify(raw,listOf(file))
    val rejectsTruncation=runCatching{ProjectArchive.verify(raw.copyOf(raw.size-1),listOf(file))}.isFailure
    val emoji="a".repeat(799)+"😊"+"b".repeat(100)+"😃"+"c".repeat(799)
    val preview=SourceChange.between("",emoji).preview()
    val validText=preview.toByteArray().decodeToString()==preview
    println("rejectsTruncation=$rejectsTruncation validUnicodePreview=$validText")
    val expected=args.single()=="fixed"
    check(rejectsTruncation==expected&&validText==expected)
}
