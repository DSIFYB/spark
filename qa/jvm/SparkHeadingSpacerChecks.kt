package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Exact Word-specific heading spacer policy. Verify source offsets, normal
 * blank paragraphs, table spacers and deliberate page breaks remain intact. */
fun main(){
    val source="""# Заголовок

## Раздел

Первый обычный абзац.

Второй обычный абзац.

## Таблица

| A | B |
| --- | --- |
| 1 | 2 |

## Перед явным переносом

[PAGE_BREAK]
## Следующий раздел

Последний текст."""
    val parsed=DocumentStructure.parse(source,true)
    check(parsed.ranges.size==parsed.blocks.size)
    check(parsed.blocks.count{it==DocumentStructure.Block.PageBreak}==1)
    val bytes=ByteArrayOutputStream().also{ArtifactEncoding.write(ArtifactFormat.DOCX,source,it,workDocument=true)}.toByteArray()
    var xml:ByteArray?=null
    ZipInputStream(ByteArrayInputStream(bytes)).use{zip->while(true){val e=zip.nextEntry?:break;if(e.name=="word/document.xml")xml=zip.readBytes();zip.closeEntry()}}
    val db=DocumentBuilderFactory.newInstance().apply{isNamespaceAware=true;setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)}.newDocumentBuilder()
    val dom=db.parse(ByteArrayInputStream(checkNotNull(xml)))
    val ns="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    val body=dom.getElementsByTagNameNS(ns,"body").item(0)
    val blocks=(0 until body.childNodes.length).mapNotNull{body.childNodes.item(it) as? Element}
    fun style(el:Element)=(el.getElementsByTagNameNS(ns,"pStyle").item(0) as? Element)?.getAttributeNS(ns,"val")
    fun text(el:Element)=(0 until el.getElementsByTagNameNS(ns,"t").length).joinToString(""){el.getElementsByTagNameNS(ns,"t").item(it).textContent}
    val flags=blocks.withIndex().filter{it.value.localName=="p"&&it.value.getElementsByTagNameNS(ns,"keepNext").length>0}
    check(flags.size==4){"flags=$flags"}
    for((i,el) in flags){
        check(style(el)=="Normal"&&text(el).isBlank())
        val prior=blocks[i-1];val next=blocks[i+1]
        check(style(prior)?.let{it=="Title"||it.startsWith("Heading")}==true)
        check(next.localName=="tbl"||next.localName=="p"&&text(next).isNotBlank())
        val spacing=el.getElementsByTagNameNS(ns,"spacing").item(0) as Element
        check(spacing.getAttributeNS(ns,"line")=="80"&&spacing.getAttributeNS(ns,"lineRule")=="exact")
    }
    val tbl=blocks.indexOfFirst{it.localName=="tbl"};check(tbl>0)
    check(blocks[tbl-1].getElementsByTagNameNS(ns,"keepNext").length==1)
    val breaks=dom.getElementsByTagNameNS(ns,"br")
    check((0 until breaks.length).count{(breaks.item(it) as Element).getAttributeNS(ns,"type")=="page"}==1)
    check(dom.documentElement.textContent.contains("Последний текст."))
    println("PASS Word heading spacer: exactly 4 blank-after-heading/body-or-table keepNext flags, compact separators and source anchors, table spacer and explicit page break preserved")
}
