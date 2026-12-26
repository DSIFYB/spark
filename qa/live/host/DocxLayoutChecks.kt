package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.json.JSONObject

private const val ALL="[SPARK_DOCX_STYLE title=center body=justify first_line=1.25cm]"
private const val W="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private fun fixture(file:File):String {
    val rows=file.readLines()
    val out=mutableListOf<String>()
    var table=false
    for((i,line) in rows.withIndex()){
        if(i==0){out+="# "+line;continue}
        if(line.contains(';')){
            val cells=line.split(';')
            out+="| "+cells.joinToString(" | ")+" |"
            if(!table){out+="| --- | ---: | ---: |";table=true}
        }else{
            table=false
            out+=when{
                line.startsWith("1.1. ")->"### "+line
                Regex("^[123]\\. ").containsMatchIn(line)->"## "+line
                else->line
            }
        }
    }
    return out.joinToString("\n").trimEnd()
}
private fun xml(file:File,part:String):Element=ZipFile(file).use{zip->
    val factory=DocumentBuilderFactory.newInstance().apply{
        isNamespaceAware=true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)
        setFeature("http://xml.org/sax/features/external-general-entities",false)
        setFeature("http://xml.org/sax/features/external-parameter-entities",false)
    }
    zip.getInputStream(zip.getEntry(part)).use{factory.newDocumentBuilder().parse(it).documentElement}
}
private fun elements(e:Element,name:String)=e.getElementsByTagNameNS(W,name).let{n->(0 until n.length).map{n.item(it) as Element}}
private fun child(e:Element,name:String)= (0 until e.childNodes.length).map{e.childNodes.item(it)}
    .filterIsInstance<Element>().singleOrNull{it.localName==name&&it.namespaceURI==W}
private fun attr(e:Element?,key:String)=e?.getAttributeNS(W,key)?.takeUnless(String::isEmpty)
private fun text(p:Element)=elements(p,"t").joinToString(""){it.textContent}
private fun style(p:Element)=attr(child(checkNotNull(child(p,"pPr")),"pStyle"),"val")
private fun checkDoc(file:File,title:Boolean,justify:Boolean,indent:Boolean){
    val root=xml(file,"word/document.xml")
    val body=checkNotNull(child(root,"body"))
    val ps=elements(body,"p")
    check(ps.none{text(it).contains("[SPARK_DOCX_STYLE")})
    var titles=0;var normals=0;var tableCells=0;var other=0
    for(p in ps){
        val pr=checkNotNull(child(p,"pPr"))
        val jc=attr(child(pr,"jc"),"val");val first=attr(child(pr,"ind"),"firstLine")
        when{
            style(p)=="Title"->{titles++;check(jc==if(title)"center" else null);check(first==null)}
            style(p)=="Normal"&&text(p).isNotBlank()&&child(pr,"numPr")==null->{
                normals++;check(jc==if(justify)"both"else null);check(first==if(indent)"709"else null)
            }
            style(p) in setOf("TableText","TableHeaderText")->{tableCells++;check(jc!="both"&&first==null)}
            else->{other++;check(jc!="both"&&first==null)}
        }
    }
    check(titles==1&&normals>0&&tableCells>0&&other>0)
}
private fun docxEnvelope(content:String)=JSONObject().put("kind","file").put("name","report.docx").put("content",content).toString()
fun main(args:Array<String>){
    val out=File(args[0]).apply{mkdirs()}
    val md=fixture(File(args[1]))
    // Baseline-only mode emits exact old export without invoking new APIs.
    if(args.getOrNull(2)=="baseline"){
        File(out,"baseline-default.docx").outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,md,it)}
        println("BASELINE default emitted");return
    }
    val raw=ALL+"\n"+md
    val intent=ChatArtifactIntent(ArtifactFormat.DOCX)
    val rawEnvelope="```spark-document report.docx\n"+raw+"\n```"
    val draft=ChatArtifact.parseResponse(rawEnvelope,intent) as ChatArtifactReply.Draft
    check(draft.content==raw)
    check(ChatArtifact.parseResponse(docxEnvelope(raw),intent) is ChatArtifactReply.Draft)
    SmokeHost().use{h->
        val record=h.create(draft)
        val f=h.materialize(record)
        val bytes=f.readBytes()
        File(out,"result.docx").writeBytes(bytes)
        checkDoc(f,true,true,true)
        check(f.delete())
        val recreated=h.materialize(record)
        check(recreated.readBytes().contentEquals(bytes)&&record.content==raw)
    }
    // Same exact old default source is byte-identical to prior exporter.
    val default=File(out,"default.docx")
    default.outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,md,it)}
    checkDoc(default,false,false,false)
    val baseline=File(out,"baseline-default.docx")
    check(baseline.isFile&&baseline.readBytes().contentEquals(default.readBytes()))
    for((line,values) in listOf(
        "[SPARK_DOCX_STYLE title=center]" to listOf(true,false,false),
        "[SPARK_DOCX_STYLE body=justify]" to listOf(false,true,false),
        "[SPARK_DOCX_STYLE first_line=1.25cm]" to listOf(false,false,true)
    )){
        val f=File(out,"partial-${values.indexOf(true)}.docx")
        f.outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,line+"\n"+md,it)}
        checkDoc(f,values[0],values[1],values[2])
    }
    val invalids=listOf("[SPARK_DOCX_STYLE title=right]\n$md","[SPARK_DOCX_STYLE first_line=9cm]\n$md",
        "[SPARK_DOCX_STYLE title=center title=center]\n$md","[SPARK_DOCX_STYLE]\n$md",
        "$md\n$ALL",ALL+"\n"+ALL+"\n"+md,ALL+"\n",ALL+"\n[PAGE_BREAK]")
    for(value in invalids){
        check(ChatArtifact.parseResponse(docxEnvelope(value),intent) is ChatArtifactReply.Invalid)
        check(runCatching{ArtifactEncoding.write(ArtifactFormat.DOCX,value,ByteArrayOutputStream())}.isFailure)
    }
    for(format in listOf(ArtifactFormat.PDF,ArtifactFormat.MD,ArtifactFormat.TXT,ArtifactFormat.HTML,ArtifactFormat.CSV)){
        val envelope=JSONObject().put("kind","file").put("name","x.${format.extension}").put("content",raw).toString()
        check(ChatArtifact.parseResponse(envelope,ChatArtifactIntent(format)) is ChatArtifactReply.Invalid)
        check(runCatching{ArtifactEncoding.validateSource(format,raw)}.isFailure)
    }
    val batch=JSONObject().put("kind","files").put("files",org.json.JSONArray().put(JSONObject().put("name","x.docx").put("content",raw))
        .put(JSONObject().put("name","x.md").put("content","# Other file"))).toString()
    val batchIntent=ChatArtifactIntent(ArtifactFormat.DOCX,additionalFormats=listOf(ArtifactFormat.MD))
    check(ChatArtifact.parseResponse(batch,batchIntent) is ChatArtifactReply.Batch)
    val badBatch=JSONObject(batch);badBatch.getJSONArray("files").getJSONObject(1).put("content",raw)
    check(ChatArtifact.parseResponse(badBatch.toString(),batchIntent) is ChatArtifactReply.Invalid)
    val ordinary="[SPARK_DOCX_STYLE_NOTE] This is ordinary prose."
    val output=ByteArrayOutputStream()
    ArtifactEncoding.write(ArtifactFormat.TXT,ordinary,output)
    check(output.toString(Charsets.UTF_8)==ordinary)
    // The preview maps exact visible UTF-16 source spans into the full
    // persisted content (including the hidden first line, CRLF and emoji).
    val edited=ALL+"\r\n# Заголовок\n\nТекст 🌿 **важно**\n\n| X | Y |\n|---|---|\n| А | Б |"
    val parsed=DocumentStructure.parseDocx(edited,true)
    check(parsed.ranges.first().start==ALL.length+2)
    val spans=parsed.blocks.flatMap{block->when(block){
        is DocumentStructure.Block.Paragraph->block.spans
        is DocumentStructure.Block.Table->block.rows.flatten().flatten()
        DocumentStructure.Block.PageBreak->emptyList()
    }}
    val slices=spans.flatMap{span->span.sourceSlices.map{span to it}}
    check(slices.isNotEmpty())
    for((span,slice) in slices){
        check(slice.sourceStart>=ALL.length+2)
        check(span.text.substring(slice.visibleStart,slice.visibleStart+slice.length)==edited.substring(slice.sourceStart,slice.sourceStart+slice.length))
    }
    val docPrompt=ChatArtifact.prepare(listOf(ChatMessage("user","fixture")),intent).last().text
    val pdfPrompt=ChatArtifact.prepare(listOf(ChatMessage("user","fixture")),ChatArtifactIntent(ArtifactFormat.PDF)).last().text
    check(ALL in docPrompt&&"SPARK_DOCX_STYLE" !in pdfPrompt)
    // Intentionally distinguish offline export from a successful model run.
    File(out,"result.json").writeText(JSONObject().put("committed",false).put("artifact_verified",true).put("committed_docx_count",1).put("rounds",0).toString())
    println("PASS actual DOCX artifact, exact cache regeneration, old default byte-identical, 3 independent options, malformed/other format/batch rules, preview UTF-16 slices, DOCX-only guidance")
}
