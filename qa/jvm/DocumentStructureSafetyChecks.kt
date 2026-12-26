package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import java.io.ByteArrayInputStream

fun main() {
    fun parse(s:String)=DocumentStructure.parse(s)
    fun paragraph(p:DocumentStructure.Block)=p as DocumentStructure.Block.Paragraph
    fun plain(p:DocumentStructure.Block)=DocumentStructure.text(paragraph(p).spans)
    val raw="Вступление 🌙\nПример: 中文 <тег> & \"кавычки\"\nСтрока\tколонка\nКонец"
    check(parse(raw).blocks.joinToString("\n"){plain(it)}==raw)
    val money="Стоит $5 и $10; номер 01. строка"
    check(plain(parse(money).blocks.single())==money)
    val bare="TeX без маркеров: \\frac{1}{3}, \\begin{pmatrix}1&2\\\\3&4\\end{pmatrix}"
    check(plain(parse(bare).blocks.single())==bare)
    val unsupported="Формула: $\\unsupported{ABC}$ и \\(\\sqrt[3]{x}\\)."
    check(plain(parse(unsupported).blocks.single())==unsupported)
    check(DocumentStructure.math("\\input{abc}")==null)
    check(DocumentStructure.math("\\frac{"+ "{".repeat(900)+"a"+"}".repeat(900)+"}{b}")==null)
    println("PASS legacy Cyrillic/CJK/emoji/tab and unmarked TeX exact; unsupported commands and currency remain literal")
    val doc=parse("# Title\n## Section\n### Subsection\n- **bold** item\n7. first\n8. second\n2. new\n| Property | Value |\n|---|---|\n| A | \\( |x| \\) |\n| X | y\\|z |\n| ragged |")
    check(doc.blocks.take(3).map{paragraph(it).style}==listOf("Title","Heading1","Heading2"))
    check(paragraph(doc.blocks[3]).spans.first().bold)
    check(doc.orderedStarts.values.toList()==listOf(7,2))
    check(paragraph(doc.blocks[4]).listId==paragraph(doc.blocks[5]).listId)
    check(paragraph(doc.blocks[6]).listId!=paragraph(doc.blocks[5]).listId)
    val table=doc.blocks.filterIsInstance<DocumentStructure.Block.Table>().single()
    check(table.rows.size==3&&table.rows.all{it.size==2})
    check(DocumentStructure.text(table.rows[1][1])=="|x|")
    check(DocumentStructure.text(table.rows[2][1])=="y|z")
    check(plain(doc.blocks.last())=="| ragged |")
    println("PASS true section hierarchy, bold, exact list starts/restarts, escaped pipe, explicit math absolute value, ragged table fallback")
    val formulae=listOf("\\frac{1}{2}","\\sqrt{2}","x_0^2","\\int_{0}^{1}x^2\\,dx=\\frac{1}{3}",
        "\\begin{pmatrix}1&2\\\\3&4\\end{pmatrix}")
    check(formulae.all{DocumentStructure.math(it)!=null})
    val matrix=checkNotNull(DocumentStructure.math(formulae.last()))
    check(DocumentStructure.mathText(matrix)=="([1, 2]; [3, 4])")
    check(DocumentStructure.math("\\begin{pmatrix}1&2\\\\3\\end{pmatrix}")==null)
    val longExpression="x".repeat(1200)
    check(plain(parse("\\($longExpression\\)").blocks.single())=="\\($longExpression\\)")
    println("PASS bounded native math semantics (fraction, root, scripts, integral, matrix) and ragged/overbound literal fallback")
    val fenced=parse("Before\n```text\n[PAGE_BREAK]\n# literal\n```\nAfter")
    check(fenced.blocks.none{it==DocumentStructure.Block.PageBreak})
    check(fenced.blocks.drop(1).take(2).map{paragraph(it).style}==listOf("Code","Code"))
    check(plain(fenced.blocks[1])=="[PAGE_BREAK]"&&plain(fenced.blocks[2])=="# literal")
    for(s in listOf("[PAGE_BREAK]\nA","A\n[PAGE_BREAK]","A\n[PAGE_BREAK]\n\n[PAGE_BREAK]\nB",
        "```\n```\n[PAGE_BREAK]\nB","A\u0000B","A\uD800")){
        check(runCatching{ArtifactEncoding.write(ArtifactFormat.DOCX,s,ByteArrayOutputStream())}.isFailure){s}
    }
    val sections=buildString{
        appendLine("# Study guide")
        for(i in 1..10){
            appendLine("## Section $i")
            appendLine("Distinct explanation for exercise $i, no page breaks.")
        }
    }
    val long=parse(sections)
    check(long.blocks.filterIsInstance<DocumentStructure.Block.Paragraph>().count{it.style=="Heading1"}==10)
    check(long.blocks.none{it==DocumentStructure.Block.PageBreak})
    println("PASS no artificial pagination; literal break in code; reject empty rendered sections and illegal XML")
    val bytes=ByteArrayOutputStream().also{ArtifactEncoding.write(ArtifactFormat.DOCX,sections,it)}.toByteArray()
    val entries=mutableMapOf<String,String>()
    ZipInputStream(ByteArrayInputStream(bytes)).use{zip->while(true){
        val e=zip.nextEntry?:break;entries[e.name]=String(zip.readBytes(),Charsets.UTF_8)
    }}
    check(entries.keys.size==7)
    check(entries["word/document.xml"]!!.contains("<w:pStyle w:val=\"Heading1\"/>"))
    check(!entries["word/document.xml"]!!.contains("w:type=\"page\""))
    check(entries["word/footer1.xml"]!!.contains("> PAGE <"))
    check(entries.values.none{it.contains("TargetMode=\"External\"")||it.contains("<!DOCTYPE")})
    val again=ByteArrayOutputStream().also{ArtifactEncoding.write(ArtifactFormat.DOCX,sections,it)}.toByteArray()
    check(bytes.contentEquals(again))
    println("PASS deterministic actual native DOCX parts, page number field, no external references/DOCTYPE/macros")
}
