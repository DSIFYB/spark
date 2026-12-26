package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

private object Acceptance130DocResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}
private val source="""
# Матрицы и интегралы
Краткий учебный пример. **Определитель** квадратной матрицы помогает проверить обратимость.

## Матрицы
| Матрица | Значение |
|---|---|
| A | det A = −2 |
| B | det B = 1 |

$$\begin{pmatrix}1&2\\3&4\end{pmatrix}$$
- Проверить размер.
- Подставить числа.

[PAGE_BREAK]
## Интегралы
Пример вычисления: $\frac{x^3}{3}$.
$$\int_{0}^{1}x^2\,dx=\frac{1}{3}$$
**Итог:** проверяем результат.
""".trim()

/** Same canonical source for structured on-screen blocks and encoded Word.
 * Android StaticLayout and PdfDocument cannot execute on this host. */
fun main(args:Array<String>){
    val home=Files.createTempDirectory("spark130-acceptance-document-").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},Acceptance130DocResolver)
        val store=ChatStore(ctx);val chat=store.newChat()
        val record=ChatArtifact.create(ctx,ChatArtifactReply.Draft(ArtifactFormat.DOCX,"math-fixture.docx",source))
        val msg=ChatMessage("assistant",ChatArtifact.summary(record),chatArtifact=record)
        store.saveChat(chat.copy(messages=listOf(ChatMessage("user","Сделай DOCX по математике"),msg)))
        val original=ChatArtifact.materialize(ctx,record).file.readBytes()
        val canonical=checkNotNull(DocumentSourceResolver.resolve(ctx,DocumentOrigin(DocumentOriginKind.CHAT,chat.id,msg.id)))
        check(canonical.text==source)
        val h0=DocumentVersionStore(ctx).read(canonical);check(h0.head==1)
        val parsed=DocumentStructure.parse(canonical.text,withSourceSlices=true)
        check(parsed.blocks.size==parsed.ranges.size&&parsed.blocks.any{it is DocumentStructure.Block.Table})
        val paragraph=parsed.blocks.indexOfFirst{it is DocumentStructure.Block.Paragraph&&it.spans.any{span->span.text=="Определитель"&&span.bold}}
        check(paragraph>=0)
        val span=(parsed.blocks[paragraph] as DocumentStructure.Block.Paragraph).spans.first{it.text=="Определитель"&&it.bold}
        val range=checkNotNull(DocumentAnchor.locate(source,parsed.ranges[paragraph],span.text,0,span.text.length,span.sourceSlices))
        check(source.substring(range.start,range.end)=="Определитель")
        val repeated="Повтор Повтор";val rep=DocumentStructure.parse(repeated,withSourceSlices=true)
        val repSpan=(rep.blocks.single() as DocumentStructure.Block.Paragraph).spans.single()
        check(DocumentAnchor.locate(repeated,rep.ranges.single(),repSpan.text,7,13,repSpan.sourceSlices)==DocumentStructure.SourceRange(7,13))
        val note=DocumentNote(newLocalId(),1,range.start,range.end,chatArtifactDigest("Определитель"),"Уточнить смысл")
        val sidecars=DocumentSidecars(ctx)
        check(sidecars.changeNotes(canonical,h0,emptyList(),listOf(note)))
        check(!sidecars.changeNotes(canonical,h0,emptyList(),emptyList()))
        check(DocumentSidecars(ctx).notes(canonical,h0)==listOf(note))
        val change=source.replaceRange(range.start,range.end,"Детерминант")
        val edit=DocumentDraft(1,chatArtifactDigest(source),change,range.start,range.start+11)
        check(sidecars.writeDraft(canonical,h0,edit)&&sidecars.draft(canonical,h0)==edit)
        val h2=checkNotNull(DocumentVersionStore(ctx).append(canonical,h0,1,change,DocumentEditKind.MANUAL,
            verifySource={DocumentSourceResolver.resolve(ctx,canonical.origin)==canonical},now=1_000L))
        check(h2.head==2&&h2.sourceAt(canonical,1)==source&&h2.sourceAt(canonical,2)==change)
        check(sidecars.draft(canonical,h2)==null) // don't resurrect already committed draft
        check(sidecars.notes(canonical,h2)==listOf(note)&&note.version==1) // no silent relocation
        check(!sidecars.changeNotes(canonical,h0,listOf(note),emptyList())) // stale version snapshot
        check(store.getChat(chat.id)?.messages?.last()?.chatArtifact==record)
        check(ChatArtifact.materialize(ctx,record).file.readBytes().contentEquals(original))

        val output=args.firstOrNull()?.let(::File)?:File(home,"output")
        check(output.isDirectory||output.mkdirs())
        val v1=File(output,"acceptance130-v1.docx");val v2=File(output,"acceptance130-v2.docx")
        check(!v1.exists()&&!v2.exists());v1.writeBytes(original)
        val savedV2=ArtifactStore(ctx).prepare(ArtifactFormat.DOCX,"math-fixture_v2.docx",h2.sourceAt(canonical,2)!!,workDocument=true)
        v2.writeBytes(savedV2.file.readBytes())
        val w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        val m="http://schemas.openxmlformats.org/officeDocument/2006/math"
        for((f,term) in listOf(v1 to "Определитель",v2 to "Детерминант")){
            ZipFile(f).use{zip->
                check(listOf("word/document.xml","word/styles.xml","word/numbering.xml","word/_rels/document.xml.rels").all{zip.getEntry(it)!=null})
                val doc=zip.getInputStream(zip.getEntry("word/document.xml")).use{stream->DocumentBuilderFactory.newInstance().apply{isNamespaceAware=true}.newDocumentBuilder().parse(stream)}
                val all=doc.documentElement.textContent
                check(term in all&&"## " !in all&&"**" !in all&&"Уточнить смысл" !in all)
                check(doc.getElementsByTagNameNS(w,"tbl").length==1&&doc.getElementsByTagNameNS(m,"m").length==1)
                check(doc.getElementsByTagNameNS(m,"f").length>=2&&doc.getElementsByTagNameNS(w,"br").length>=1)
            }
        }
        check(v1.readBytes().contentEquals(original))
        println("PASS real ordinary DOCX and new version: native table/matrix/integrals, exact selection and anchored local note across v1/v2, stale write refused, recovered draft no replay, original cache/external copy untouched")

        // Actual user phrase and complete bare SVG between prose, not a
        // specially contrived raw-code request. Output bytes are a real SVG.
        val ask=listOf(ChatMessage("user","нарисуй SVG пеликан"))
        val expected=ChatCapabilities.shouldPresentWidget(ask)
        check(expected&&!ChatCapabilities.sourceOnly(ask))
        val svg="<svg viewBox=\"0 0 120 80\" xmlns=\"http://www.w3.org/2000/svg\"><path d=\"M10 55 Q60 0 110 55\" stroke=\"black\" fill=\"none\"/><circle cx=\"75\" cy=\"25\" r=\"3\"/></svg>"
        val message="Вот рисунок пеликана.\n$svg\nЭто простой силуэт."
        val block=WidgetProtocol.responseBlocks(message,expected,false).single()
        check(block.closed&&WidgetProtocol.isWidgetOpening(block.header,block.code,0,expected,false,false))
        check(message.substring(0,block.start).contains("Вот рисунок")&&message.substring(block.end).contains("Это простой силуэт"))
        val file=checkNotNull(WidgetProtocol.exportFile(block.code));check(file.extension=="svg"&&file.mime=="image/svg+xml")
        val svgXml=DocumentBuilderFactory.newInstance().apply{isNamespaceAware=true}.newDocumentBuilder().parse(ByteArrayInputStream(file.content.toByteArray()))
        check(svgXml.documentElement.namespaceURI=="http://www.w3.org/2000/svg"&&svgXml.getElementsByTagNameNS(svgXml.documentElement.namespaceURI,"path").length==1)
        val download=File(output,"acceptance130-pelican.svg");check(!download.exists());download.writeText(file.content)
        val html=checkNotNull(WidgetProtocol.exportFile("<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script><circle r=\"4\"/></svg>"))
        check(html.extension=="html") // active SVG never exported as standalone XML
        val shell=InlineWidgetMarkup.page(html.content,dark=false)
        check("sandbox=\"allow-scripts\"" in shell&&"allow-same-origin" !in shell&&"connect-src 'none'" in shell)
        val prose="Подтверждён результат [1][2]. Код `a[1][2]`, формула "+'$'+"x[1]"+'$'+", вектор [1, 2], массив[1][2], ссылка [1](https://example.org)."
        check(CitationPresentation.prose(prose,mapOf("0123456789abcdef" to "example.org")).text==prose)
        val explicit="Подтверждён результат [[src:0123456789abcdef]]. Код `a[1][2]`."
        check(CitationPresentation.prose(explicit,mapOf("0123456789abcdef" to "example.org")).text=="Подтверждён результат ‹example.org›. Код `a[1][2]`.")
        println("PASS actual renderable SVG from screenshot phrase, prose order and real SVG download bytes; active SVG only sandboxed HTML, explicit references projected without changing numeric/code/math/link examples")
    } finally {home.deleteRecursively()}
}
