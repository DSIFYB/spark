package dev.lumen.chat

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.AlignmentSpan
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import kotlin.math.ceil
import kotlin.math.max

/** Limited, dependency-free native typesetter used while KaTeX is loading or unavailable.
 * It deliberately falls back to the original expression for unsupported syntax instead of
 * silently changing the mathematics. No WebView or evaluation is used here. */
internal object NativeMath {
    sealed interface Expr {
        data class Text(val text: String, val italic: Boolean = false, val scale: Float = 1f) : Expr
        data class Row(val items: List<Expr>) : Expr
        data class Frac(val numerator: Expr, val denominator: Expr) : Expr
        data class Scripts(val base: Expr, val sub: Expr?, val sup: Expr?) : Expr
        data class Root(val body: Expr, val index: Expr?) : Expr
        data class Framed(val body: Expr) : Expr
        data class Delimiter(val symbol: String) : Expr
        data class Overline(val body: Expr, val under: Boolean = false) : Expr
        data class Lines(val items: List<Expr>) : Expr
    }

    private val operators = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ϵ",
        "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ",
        "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "varpi" to "ϖ", "rho" to "ρ",
        "sigma" to "σ", "varsigma" to "ς", "tau" to "τ", "upsilon" to "υ", "phi" to "φ", "varphi" to "ϕ",
        "chi" to "χ", "psi" to "ψ", "omega" to "ω", "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ",
        "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
        "infty" to "∞", "partial" to "∂", "nabla" to "∇", "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓",
        "approx" to "≈", "sim" to "∼", "simeq" to "≃", "cong" to "≅", "equiv" to "≡", "ne" to "≠", "neq" to "≠",
        "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "ll" to "≪", "gg" to "≫", "in" to "∈", "notin" to "∉",
        "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃", "supseteq" to "⊇", "cap" to "∩", "cup" to "∪",
        "emptyset" to "∅", "varnothing" to "∅", "forall" to "∀", "exists" to "∃", "neg" to "¬", "land" to "∧", "lor" to "∨",
        "rightarrow" to "→", "to" to "→", "leftarrow" to "←", "leftrightarrow" to "↔", "Rightarrow" to "⇒", "Leftarrow" to "⇐",
        "Leftrightarrow" to "⇔", "Longleftrightarrow" to "⟺", "longleftrightarrow" to "⟷", "Longrightarrow" to "⟹", "Longleftarrow" to "⟸", "longrightarrow" to "⟶", "longleftarrow" to "⟵", "mapsto" to "↦", "implies" to "⇒", "iff" to "⇔", "ldots" to "…", "cdots" to "⋯", "vdots" to "⋮",
        "angle" to "∠", "perp" to "⊥", "parallel" to "∥", "circ" to "∘", "bullet" to "•", "prime" to "′", "degree" to "°",
        "langle" to "⟨", "rangle" to "⟩", "lbrace" to "{", "rbrace" to "}", "lvert" to "|", "rvert" to "|", "vert" to "|",
        "lVert" to "‖", "rVert" to "‖", "Vert" to "‖", "ell" to "ℓ", "hbar" to "ℏ", "Re" to "ℜ", "Im" to "ℑ",
        "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉", "aleph" to "ℵ", "propto" to "∝"
    )
    private val big = mapOf("int" to "∫", "iint" to "∬", "iiint" to "∭", "oint" to "∮", "sum" to "∑", "prod" to "∏", "coprod" to "∐", "bigcup" to "⋃", "bigcap" to "⋂")
    private val functions = setOf("sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "log", "ln", "exp", "lim", "limsup", "liminf", "max", "min", "det", "gcd", "sup", "inf", "mod", "arg", "deg", "ker", "dim", "Pr")

    fun parse(source: String): Expr? = if(source.length > 4096) null else runCatching { Parser(source).parse() }.getOrNull()
    private class Parser(val src: String) {
        var pos = 0
        var nodes = 0
        fun parse(): Expr = row(null, 0).also { require(pos == src.length) }
        private fun skipSpaces() { while(pos < src.length && src[pos].isWhitespace()) pos++ }
        private fun row(close: Char?, depth: Int): Expr {
            require(depth < 28)
            val items = mutableListOf<Expr>()
            val lines = mutableListOf<Expr>()
            while (pos < src.length) {
                val ch = src[pos]
                if(ch == close) { pos++; return joined(lines, items) }
                require(ch != '}')
                // Explicit line break; keep a single span while stacking each equation row.
                if(src.startsWith("\\\\", pos)) { pos += 2; lines += rowExpr(items.toList()); items.clear(); continue }
                if(ch.isWhitespace()) { skipSpaces(); continue }
                if(ch == '^' || ch == '_') {
                    require(items.isNotEmpty()); pos++
                    val operand = argument(depth+1)
                    val prev = items.removeAt(items.lastIndex)
                    val scripts = prev as? Expr.Scripts
                    val isSub = ch == '_'
                    require(if (isSub) scripts?.sub == null else scripts?.sup == null)
                    items += Expr.Scripts(scripts?.base ?: prev, if(isSub) operand else scripts?.sub, if(!isSub) operand else scripts?.sup)
                } else {
                    items += atom(depth+1)
                }
            }
            require(close == null)
            return joined(lines, items)
        }
        private fun joined(lines:List<Expr>, items:List<Expr>):Expr = if(lines.isEmpty()) rowExpr(items) else Expr.Lines(lines + rowExpr(items))
        private fun rowExpr(items:List<Expr>): Expr = if(items.size == 1) items.single() else Expr.Row(items.toList())
        private fun argument(depth:Int):Expr { skipSpaces(); require(pos < src.length); return atom(depth+1) }
        private fun delimiter():Expr {
            skipSpaces(); require(pos < src.length)
            if(src[pos] == '\\') {
                pos++; val cmd = command(); val token = when(cmd) { "{" -> "{"; "}" -> "}"; "|" -> "‖"; else -> operators[cmd] ?: error("delimiter") }
                return Expr.Delimiter(token)
            }
            val c = src[pos++]; require(c in "()[]|.<>" )
            return Expr.Delimiter(if(c=='.') "" else c.toString())
        }
        private fun command():String {
            require(pos < src.length)
            val start=pos
            if(src[pos].isLetter()) { while(pos<src.length && src[pos].isLetter()) pos++ } else pos++
            return src.substring(start,pos)
        }
        private fun rawGroup():String {
            skipSpaces();require(pos<src.length && src[pos++]=='{');val start=pos;var level=1
            while(pos<src.length) {
                val c=src[pos++]; if(c=='\\'&&pos<src.length) { if(src[pos] in "{}%_$#&") pos++; continue }
                if(c=='{') level++ else if(c=='}') { level--; if(level==0) return src.substring(start,pos-1).replace(Regex("\\\\([{}%_$#&])"), "$1") }
                require(level<28)
            };error("group")
        }
        private fun atom(depth:Int):Expr {
            require(++nodes<=768 && depth<28 && pos<src.length)
            val c=src[pos++]
            if(c=='{') return row('}', depth+1)
            if(c!='\\') {
                require(c !in "}^_&")
                return Expr.Text(if(c=='-') "−" else c.toString(), c.isLetter() && c.code < 128)
            }
            val cmd=command()
            operators[cmd]?.let{return Expr.Text(it)}
            big[cmd]?.let{return Expr.Text(it,scale=1.42f)}
            if(cmd in functions) return Expr.Text("$cmd ")
            return when(cmd){
                "frac", "dfrac", "tfrac" -> Expr.Frac(argument(depth+1),argument(depth+1))
                "sqrt" -> { skipSpaces(); val index=if(pos<src.length && src[pos]=='['){ pos++;row(']',depth+1) }else null; Expr.Root(argument(depth+1),index) }
                "boxed" -> Expr.Framed(argument(depth+1))
                "overline", "bar" -> Expr.Overline(argument(depth+1))
                "underline" -> Expr.Overline(argument(depth+1),true)
                "left", "right", "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "biggl", "biggr", "Biggl", "Biggr", "middle" -> delimiter()
                "text","textrm","textnormal","mbox","operatorname","mathrm","mathbf","mathit","mathsf","mathtt","mathnormal" -> Expr.Text(rawGroup().also{require('\\' !in it)})
                "," -> Expr.Text(" ",scale=.55f)
                ":", ";", " ", "quad", "qquad" -> Expr.Text(if(cmd=="qquad") "    " else if(cmd=="quad") "  " else " ")
                "!", "displaystyle", "textstyle", "scriptstyle", "limits", "nolimits" -> Expr.Row(emptyList())
                "{","}","%","#","&","_","$" -> Expr.Text(cmd)
                "|" -> Expr.Text("‖")
                else -> error("unsupported command")
            }
        }
    }

    /** Legal visual line-break groups, not a rewrite of the expression. Only top-level
     * additive/relational operators can end a group; grouped fractions/scripts and bracket
     * contents stay indivisible. Any unbalanced or ambiguous bar expression stays whole. */
    fun breakGroups(expr:Expr):List<Expr> {
        val row=expr as? Expr.Row ?: return listOf(expr)
        val breaks=setOf("+","−","-","=","≠","≤","≥","<",">","≈","≡","⇔","⇒","⇐","⟺","⟹","⟸","→","←","↔","⟶","⟵","⟷")
        val opening=setOf("(","[","{","⟨","⌊","⌈")
        val closing=mapOf(")" to "(","]" to "[","}" to "{","⟩" to "⟨","⌋" to "⌊","⌉" to "⌈")
        val stack=ArrayList<String>();val groups=ArrayList<Expr>();var chunk=ArrayList<Expr>()
        for(item in row.items){
            val glyph=when(item){is Expr.Text->item.text;is Expr.Delimiter->item.symbol;else->null}
            if(glyph=="|"||glyph=="‖")return listOf(expr)
            if(glyph in opening)stack.add(glyph!!)
            if(glyph in closing){if(stack.lastOrNull()!=closing[glyph])return listOf(expr);stack.removeAt(stack.lastIndex)}
            chunk.add(item)
            if(stack.isEmpty()&&glyph in breaks&&chunk.size>1){
                groups.add(Expr.Row(chunk.toList()));chunk=ArrayList()
            }
        }
        if(stack.isNotEmpty())return listOf(expr)
        if(chunk.isNotEmpty())groups.add(Expr.Row(chunk.toList()))
        return if(groups.size>1)groups else listOf(expr)
    }

    private data class Box(val width:Float,val up:Float,val down:Float,val draw:(Canvas,Float,Float)->Unit)
    private fun layout(expr:Expr, paint:Paint):Box {
        val s=paint.textSize
        fun at(scale:Float)=Paint(paint).apply{textSize=s*scale}
        fun glyph(text:String,italic:Boolean=false,scale:Float=1f):Box {
            val p=at(scale);if(italic) p.typeface=Typeface.create(p.typeface, Typeface.ITALIC)
            val fm=p.fontMetrics
            return Box(p.measureText(text), -fm.ascent, fm.descent){c,x,y->c.drawText(text,x,y,p)}
        }
        fun line(c:Canvas,x1:Float,y1:Float,x2:Float,y2:Float){ val p=Paint(paint).apply{strokeWidth=max(1f, s*.045f)};c.drawLine(x1,y1,x2,y2,p) }
        return when(expr) {
            is Expr.Text -> glyph(expr.text,expr.italic,expr.scale)
            is Expr.Delimiter -> glyph(expr.symbol,scale=1.15f)
            is Expr.Row -> {
                val bs=expr.items.map{layout(it,paint)};val width=bs.sumOf{it.width.toDouble()}.toFloat();val up=bs.maxOfOrNull{it.up}?:0f;val down=bs.maxOfOrNull{it.down}?:0f
                Box(width,up,down){c,x,y->var xx=x;for(b in bs){b.draw(c,xx,y);xx+=b.width}}
            }
            is Expr.Lines -> {
                val bs=expr.items.map{layout(it,paint)};val width=bs.maxOfOrNull{it.width}?:0f;val gap=s*.20f;val heights=bs.sumOf{(it.up+it.down).toDouble()}.toFloat()+gap*(bs.size-1).coerceAtLeast(0)
                Box(width,heights/2+s*.20f,heights/2-s*.20f){c,x,y->var yy=y-heights/2-s*.20f;for(b in bs){yy+=b.up;b.draw(c,x+(width-b.width)/2,yy);yy+=b.down+gap}}
            }
            is Expr.Frac -> {
                val a=layout(expr.numerator,at(.83f));val b=layout(expr.denominator,at(.83f));val pad=s*.12f;val gap=s*.12f;val w=max(a.width,b.width)+2*pad;val lineY=-s*.18f;val ay=lineY-gap-a.down;val by=lineY+gap+b.up
                Box(w,a.up-ay,by+b.down){c,x,y->a.draw(c,x+(w-a.width)/2,y+ay);b.draw(c,x+(w-b.width)/2,y+by);line(c,x,y+lineY,x+w,y+lineY)}
            }
            is Expr.Scripts -> {
                val b=layout(expr.base,paint);val sub=expr.sub?.let{layout(it,at(.65f))};val sup=expr.sup?.let{layout(it,at(.65f))};val dySub=max(s*.38f,b.down+s*.08f);val dySup=-max(s*.60f,b.up-s*.18f);val dx=b.width+s*.02f;val w=dx+max(sub?.width?:0f,sup?.width?:0f)
                Box(w,max(b.up,(sup?.up?:0f)-dySup),max(b.down,(sub?.down?:0f)+dySub)){c,x,y->b.draw(c,x,y);sub?.draw?.invoke(c,x+dx,y+dySub);sup?.draw?.invoke(c,x+dx,y+dySup)}
            }
            is Expr.Root -> {
                val b=layout(expr.body,paint);val index=expr.index?.let{layout(it,at(.55f))};val r=glyph("√",scale=max(1.05f,(b.up+b.down)/(s*1.10f)));val dx=max(r.width-s*.06f,index?.width?:0f);val up=max(r.up,b.up+s*.12f);val down=max(r.down,b.down);val w=dx+b.width+s*.08f
                Box(w,up,down){c,x,y->r.draw(c,x,y);index?.draw?.invoke(c,x,y-s*.45f);b.draw(c,x+dx,y);line(c,x+dx,y-b.up-s*.07f,x+w,y-b.up-s*.07f)}
            }
            is Expr.Framed -> {
                val b=layout(expr.body,paint);val p=s*.16f;val w=b.width+2*p
                Box(w,b.up+p,b.down+p){c,x,y->b.draw(c,x+p,y);line(c,x,y-b.up-p,x+w,y-b.up-p);line(c,x,y+b.down+p,x+w,y+b.down+p);line(c,x,y-b.up-p,x,y+b.down+p);line(c,x+w,y-b.up-p,x+w,y+b.down+p)}
            }
            is Expr.Overline -> {
                val b=layout(expr.body,paint);val pad=s*.09f;val yLine=if(expr.under)b.down+pad else -b.up-pad
                Box(b.width,b.up+if(expr.under)0f else pad*2,b.down+if(expr.under)pad*2 else 0f){c,x,y->b.draw(c,x,y);line(c,x,y+yLine,x+b.width,y+yLine)}
            }
        }
    }

    private class MathSpan(private val expr:Expr, private val maxWidth:Int):ReplacementSpan(){
        private var size=-1f; private var color=0; private var face:Typeface?=null; private lateinit var box:Box
        private fun result(paint:Paint):Box {
            if(size==paint.textSize && color==paint.color && face==paint.typeface && ::box.isInitialized) return box
            size=paint.textSize;color=paint.color;face=paint.typeface
            val p=Paint(paint);p.typeface=Typeface.SERIF
            var b=layout(expr,p)
            // Canvas transform (rather than remeasuring a hinted smaller font) guarantees
            // even fractions/brackets reserve the exact scaled area. Keep bearing protection.
            val limit=(maxWidth-2).coerceAtLeast(1).toFloat()
            if(b.width>0f && limit/b.width<.62f){
                val groups=breakGroups(expr)
                if(groups.size>1){
                    val sizes=groups.map{layout(it,p).width}
                    val target=max(limit/.82f,sizes.maxOrNull()?:limit)
                    val rows=ArrayList<Expr>();var current=ArrayList<Expr>();var width=0f
                    groups.zip(sizes).forEach{(group,partWidth)->
                        if(current.isNotEmpty()&&width+partWidth>target){rows.add(Expr.Row(current.toList()));current=ArrayList();width=0f}
                        current.add(group);width+=partWidth
                    }
                    if(current.isNotEmpty())rows.add(Expr.Row(current.toList()))
                    if(rows.size>1){ val multiline=layout(Expr.Lines(rows),p);if(multiline.width<b.width)b=multiline }
                }
            }
            val scale=if(b.width>limit)limit/b.width else 1f
            val drawn=b
            box=Box((b.width*scale+2).coerceAtMost(maxWidth.toFloat()),b.up*scale,b.down*scale){c,x,y->
                val saved=c.save();c.translate(x+1f,y);c.scale(scale,scale);drawn.draw(c,0f,0f);c.restoreToCount(saved)
            }
            return box
        }
        override fun getSize(paint:Paint,text:CharSequence,start:Int,end:Int,fm:Paint.FontMetricsInt?):Int {
            val b=result(paint)
            if(fm!=null){fm.ascent=minOf(fm.ascent,-ceil(b.up).toInt());fm.descent=maxOf(fm.descent,ceil(b.down).toInt());fm.top=minOf(fm.top,fm.ascent);fm.bottom=maxOf(fm.bottom,fm.descent)}
            return ceil(b.width).toInt().coerceAtLeast(1)
        }
        override fun draw(canvas:Canvas,text:CharSequence,start:Int,end:Int,x:Float,top:Int,y:Int,bottom:Int,paint:Paint){result(paint).draw(canvas,x,y.toFloat())}
    }

    fun format(text:String,maxWidth:Int,soft:Int):CharSequence {
        val body=SpannableStringBuilder()
        fun prose(str:String){
            str.split('\n').forEachIndexed{idx,line->
                if(idx>0)body.append('\n')
                if(MathMarkup.isDivider(line))return@forEachIndexed // subtle spacing, never raw ---
                val heading=line.trimStart().takeWhile{it=='#'}.length
                val mark=heading in 1..6 && line.trimStart().getOrNull(heading)==' '
                val input=when{mark->line.trimStart().drop(heading).trimStart();line.startsWith("- ")||line.startsWith("* ")->"• "+line.drop(2);else->line}
                val start=body.length
                var previous=0
                for(m in Regex("\\*\\*([^*]+)\\*\\*|`([^`]+)`|\\*([^*]+)\\*").findAll(input)){
                    body.append(input.substring(previous,m.range.first));val s=body.length
                    body.append(m.groups[1]?.value?:m.groups[2]?.value?:m.groups[3]?.value.orEmpty())
                    if(body.length>s){if(m.groups[2]!=null){body.setSpan(TypefaceSpan("monospace"),s,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);body.setSpan(BackgroundColorSpan(soft),s,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)}else body.setSpan(StyleSpan(if(m.groups[1]!=null)Typeface.BOLD else Typeface.ITALIC),s,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)}
                    previous=m.range.last+1
                }
                body.append(input.substring(previous))
                if(mark&&body.length>start){body.setSpan(StyleSpan(Typeface.BOLD),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);body.setSpan(RelativeSizeSpan(if(heading==1)1.3f else 1.12f),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)}
            }
        }
        // A readable record layout while WebView starts, with native formula spans
        // inside cells. No whole-table shrinking or multi-line canvas replacement.
        fun tableCell(cell:MathTable.Cell){
            cell.rows.forEachIndexed{row,line->
                if(row>0)body.append('\n')
                for(piece in line){
                    val start=body.length
                    body.append(piece.value)
                    if(!piece.text&&body.length>start){
                        val expr=parse(MathTable.presentationTex(piece.value))
                        if(expr!=null)body.setSpan(MathSpan(expr,maxWidth),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
        }
        fun table(table:MathTable.Table){
            if(body.isNotEmpty()&&body.last()!='\n')body.append('\n')
            // Repeat column names with their values, so the narrow native fallback
            // retains every field and the label/value association without tiny text.
            for((rowIndex,row) in table.rows.drop(1).withIndex()){
                if(rowIndex>0)body.append('\n')
                row.cells.forEachIndexed{column,cell->
                    val labelStart=body.length
                    tableCell(table.rows.first().cells[column])
                    if(body.length>labelStart){
                        body.setSpan(StyleSpan(Typeface.BOLD),labelStart,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        body.append(": ")
                    }
                    tableCell(cell)
                    body.append('\n')
                }
            }
        }
        val parts=MathMarkup.parts(text)
        for((index,part) in parts.withIndex()) {
            if(part.tex==null){if(part.code) { val start=body.length;body.append(part.codeText ?: part.raw);if(body.length>start)body.setSpan(TypefaceSpan("monospace"),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }else prose(MathMarkup.tightenProse(part.raw,parts.getOrNull(index-1)?.display==true,parts.getOrNull(index+1)?.display==true));continue}
            val recognized=if(part.display)MathTable.parse(part.tex) else null
            if(recognized!=null){table(recognized);continue}
            val expr=parse(MathTable.presentationTex(part.tex))
            if(part.display&&body.isNotEmpty()&&body.last()!='\n')body.append('\n')
            val start=body.length
            body.append(if(expr!=null)part.raw.replace('\n',' ') else part.raw)
            if(expr!=null)body.setSpan(MathSpan(expr,maxWidth),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            if(part.display){body.append('\n');body.setSpan(AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)}
        }
        return body
    }
}
