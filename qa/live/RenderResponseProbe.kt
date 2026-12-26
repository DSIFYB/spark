package dev.lumen.chat

import java.io.File
import java.nio.charset.CodingErrorAction

/** Offline QA for a synthetic response saved by a real-model smoke test.
 * Only counts/booleans are printed. No source, user text, or exception messages. */
fun main(args:Array<String>){
    try {
        require(args.size==2)
        val input=File(args[0]);require(input.isFile&&input.length()<=720_000)
        val raw=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(input.readBytes())).toString()
        require(raw.isNotBlank())
        val full=WidgetProtocol.responseBlocks(raw,true)
        val widgets=full.filter{WidgetProtocol.isWidgetOpening(it.header,it.code,0,true,!it.closed,false)}
        val block=widgets.singleOrNull()
        val valid=block!=null&&block.closed&&WidgetProtocol.renderableHtml(block.code)&&InlineWidgetMarkup.supported(block.code)
        println("INPUT chars=${raw.length} blocks=${full.size} widget_blocks=${widgets.size} complete_renderable=$valid")
        if(!valid||block==null)throw IllegalStateException()
        val rawRegion=raw.substring(block.start,block.end)
        val exact=rawRegion.contains(block.code)&&block.code.isNotBlank()
        val spansValid=full.zipWithNext().all { (a,b)->a.end<=b.start }&&full.all{it.start>=0&&it.end<=raw.length&&it.start<it.end}
        println("WIDGET chars=${block.code.length} raw=${block.raw} bounds_ok=$spansValid source_slice_ok=$exact")
        require(exact&&spansValid)
        val outside=raw.take(block.start)+raw.substring(block.end)
        // The final renderer first splits widgets, then projects prose/tables/TeX.
        // Match that segmentation so HTML/JS inside the widget cannot inflate math counts.
        val outsideSegments=buildList {
            var i=0
            full.forEach{b->add(raw.substring(i,b.start));i=b.end}
            add(raw.substring(i))
        }
        val tables=outsideSegments.flatMap{MarkdownTables.split(it)}
        val actualTables=tables.filterIsInstance<MarkdownTableSegment.Table>().map{it.table}
        val formulas=tables.flatMap{segment->when(segment){
            is MarkdownTableSegment.Text->MathMarkup.parts(segment.text)
            is MarkdownTableSegment.Table->(segment.table.header+segment.table.rows.flatten()).flatMap(MathMarkup::parts)
        }}.count{it.tex!=null}
        println("PROSE before=${raw.take(block.start).count{!it.isWhitespace()}>0} after=${raw.substring(block.end).count{!it.isWhitespace()}>0} math_tokens=$formulas tables=${actualTables.size} rows=${actualTables.sumOf{it.rows.size}} omitted_rows=${actualTables.sumOf{it.omittedRows}} clipped_tables=${actualTables.count{it.clippedCells}}")
        val markup=Regex("""(?i)</?[a-z!][a-z0-9!:-]*""").findAll(block.code).map{it.value}
            .filter{it.length>1&&!outside.contains(it,true)}.distinct().toList()
        val points=sortedSetOf<Int>()
        // Sample at most ~2K spread across the answer, plus every character
        // close to entry/exit. Never truncate the final raw response.
        val interval=maxOf(1,(raw.length+999)/1000)
        points.addAll(0..raw.length step interval)
        points.addAll(maxOf(0,block.start-24)..minOf(raw.length,block.start+192))
        points.addAll(maxOf(0,block.end-128)..minOf(raw.length,block.end+96))
        points.add(raw.length)
        var hiddenChecks=0
        var markerFailures=0
        var leakFailures=0
        var badSpans=0
        var fullMarker=false
        var coveredBody=false
        for(end in points){
            val prefix=raw.take(end)
            // MainActivity uses this same table-preview gate for a bare document.
            val containBare=WidgetProtocol.responseBlocks(prefix.take(160_000),true).any{it.raw}
            val projection=StreamPresentation.parse(prefix,true,tableProjection=if(!containBare)MarkdownTables::preview else null)
            if(projection.spans.any{it.start<0||it.end<=it.start||it.end>projection.text.length})badSpans++
            if(end==raw.length)fullMarker=projection.text.contains(WidgetProtocol.CREATING)
            if(end<block.start||end>160_000)continue // UI deliberately clips.
            if(markup.any{projection.text.contains(it,true)})leakFailures++
            if('<' !in outside&&'<' in projection.text)leakFailures++
            val active=WidgetProtocol.responseBlocks(prefix,true).firstOrNull{it.start==block.start}
            if(active!=null&&WidgetProtocol.isWidgetOpening(active.header,active.code,0,true,!active.closed,false)&&active.code.isNotBlank()){
                hiddenChecks++
                if(end>block.start&&end<=block.end)coveredBody=true
                if(!projection.text.contains(WidgetProtocol.CREATING))markerFailures++
                // Once the model markup is recognized, compare the visible
                // projection with a body-less synthetic widget in the same context.
                // This detects raw JavaScript/CSS leakage as well as HTML tags.
                if(end<=block.end&&active.end==end){
                    val leading=prefix.take(active.start)
                    val separator=if(active.raw&&leading.isNotEmpty()&&!leading.endsWith('\n'))"\n" else ""
                    val synthetic=leading+separator+"```lumen-widget\n\n```\n"
                    val expected=StreamPresentation.parse(synthetic,true,tableProjection=if(!containBare)MarkdownTables::preview else null)
                    if(projection.text.trim()!=expected.text.trim())leakFailures++
                }
            }
        }
        println("STREAM samples=${points.size} hidden_checks=$hiddenChecks body_covered=$coveredBody full_marker=$fullMarker marker_failures=$markerFailures markup_or_body_leaks=$leakFailures invalid_spans=$badSpans")
        require(hiddenChecks>0&&coveredBody&&fullMarker&&markerFailures==0&&leakFailures==0&&badSpans==0)
        File(args[1]).writeText(InlineWidgetMarkup.page(block.code,dark=false))
        println("RESULT host_success=true")
    }catch(t:Throwable){
        println("RESULT host_success=false failure_type=${t.javaClass.simpleName}")
        kotlin.system.exitProcess(1)
    }
}
