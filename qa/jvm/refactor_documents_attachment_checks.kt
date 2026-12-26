package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private class SheetResolver(private val dir:File):ContentResolver(){
    override fun getType(uri:Uri)="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream=File(dir,uri.path).inputStream()
}
private fun xlsx(dir:File,name:String,cells:String,shared:String?=null){
    val ns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    ZipOutputStream(File(dir,name).outputStream()).use{zip->
        fun xml(path:String,xml:String){zip.putNextEntry(ZipEntry(path));zip.write(xml.toByteArray());zip.closeEntry()}
        xml("xl/worksheets/sheet1.xml","<worksheet xmlns='$ns'><sheetData><row r='1'>$cells</row></sheetData></worksheet>")
        if(shared!=null)xml("xl/sharedStrings.xml","<sst xmlns='$ns'>$shared</sst>")
    }
}
fun main(args:Array<String>){
    val dir=File(args.single()).apply{mkdirs()}
    val importer=AttachmentImporter(Context(dir,dir,SheetResolver(dir)))
    val tail="x".repeat(2999)+"🌙FINAL"
    fun import(name:String)=importer.importFile(Uri("content",name),retainOriginal=true)
    xlsx(dir,"inline.xlsx","<c r='A1' t='inlineStr'><is><t>$tail</t></is></c><c r='B1'><v>42</v></c>")
    xlsx(dir,"shared.xlsx","<c r='A1' t='s'><v>0</v></c><c r='B1'><v>42</v></c>","<si><t>$tail</t></si>")
    xlsx(dir,"bad-reference.xlsx","<c r='A1' t='s'><v>12</v></c><c r='B1'><v>42</v></c>","<si><t>unused</t></si>")
    xlsx(dir,"all-missing.xlsx","<c r='A1' t='s'><v>1</v></c>","<si><t>unused</t></si>")
    xlsx(dir,"complete.xlsx","<c r='A1' t='s'><v>0</v></c><c r='B1'><v>42</v></c>","<si><r><t>точный </t></r><r><t>текст 🌙</t></r></si>")
    for(name in listOf("inline.xlsx","shared.xlsx","bad-reference.xlsx","complete.xlsx")){
        val a=import(name)
        check("B1: 42" in a.text && "FINAL" !in a.text && WorkspaceText.validUnicode(a.text))
        check(importer.loadOriginal(a).contentEquals(File(dir,name).readBytes()))
        println("XLSX $name: truncated=${a.truncated}")
        if(name=="complete.xlsx")check(!a.truncated && "A1: точный текст 🌙" in a.text)
    }
    val onlyMissing=runCatching{import("all-missing.xlsx")}
    println("XLSX sheet with only missing values accepted: ${onlyMissing.isSuccess}")
    check(listOf("inline.xlsx","shared.xlsx","bad-reference.xlsx").all{import(it).truncated}){"XLSX reported incomplete values as full text"}
    check(onlyMissing.exceptionOrNull() is AttachmentImportException){"A sheet name alone is not cell content"}
}
