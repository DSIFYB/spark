package dev.lumen.chat

import android.content.Context
import android.content.MemoryPreferences
import java.util.regex.Pattern

private val graphemes=Pattern.compile("\\X")
private fun reveal()=SmoothReplyReveal { text,at->
    val tokens=graphemes.matcher(text)
    while(tokens.find())if(tokens.end()>=at)return@SmoothReplyReveal tokens.end()
    text.length
}
private fun isBoundary(text:String,end:Int):Boolean {
    if(end==0)return true
    val tokens=graphemes.matcher(text)
    while(tokens.find())if(tokens.end()==end)return true
    return false
}

fun main(){
    val backing=mutableMapOf<String,MemoryPreferences>()
    val prefA=Context(backing)
    prefA.getSharedPreferences("original_settings",Context.MODE_PRIVATE).edit().putString("model","old-model").apply()
    check(!ReplyRevealPreferences.enabled(prefA)&&ReplyRevealPreferences.speed(prefA)==ReplyRevealSpeed.NORMAL)
    ReplyRevealPreferences.setEnabled(prefA,true)
    ReplyRevealPreferences.setSpeed(prefA,ReplyRevealSpeed.FAST)
    val prefB=Context(backing)
    check(ReplyRevealPreferences.enabled(prefB)&&ReplyRevealPreferences.speed(prefB)==ReplyRevealSpeed.FAST)
    ReplyRevealPreferences.setEnabled(prefB,false)
    check(!ReplyRevealPreferences.enabled(prefA)&&ReplyRevealPreferences.speed(prefA)==ReplyRevealSpeed.FAST)
    check(prefA.getSharedPreferences("original_settings",Context.MODE_PRIVATE).getString("model",null)=="old-model")
    prefA.getSharedPreferences("spark_reply_reveal_beta",Context.MODE_PRIVATE).edit().putString("speed","future").putString("enabled","bad-type").apply()
    check(!ReplyRevealPreferences.enabled(prefA)&&ReplyRevealPreferences.speed(prefA)==ReplyRevealSpeed.NORMAL)
    println("PASS 1 — off for legacy/new settings, retained speed and unrelated original model value, corrupt preference safe")

    val small=reveal();var fromSse=""
    for((n,chunk) in listOf("Здорово", ", мир!", " Привет.", " Это настоящий", " новый текст.").withIndex()){
        fromSse+=chunk
        check(small.project(fromSse,n*85L,ReplyRevealSpeed.NORMAL)==fromSse.length)
        check(!small.hasPending&&small.shownText()==fromSse)
    }
    println("PASS 2 — small genuine snapshot deltas all displayed immediately, no lookahead")

    val all="Полностью полученная строка. ".repeat(90)
    val paces=ReplyRevealSpeed.entries.map{speed->
        val v=reveal()
        check(v.project(all,300L,speed)==all.length-SmoothReplyReveal.MAX_TAIL_CHARS)
        check(v.hasPending)
        val pos=v.project(all,430L,speed)
        check(pos in (all.length-SmoothReplyReveal.MAX_TAIL_CHARS+1)..all.length)
        check(v.project(all,940L,speed)==all.length&&!v.hasPending)
        pos
    }
    check(paces[0]<paces[1]&&paces[1]<paces[2])
    check(reveal().project(all,300L,null)==all.length)
    val huge=all.repeat(100)
    check(reveal().project(huge,101L,ReplyRevealSpeed.SLOW)==huge.length)
    println("PASS 3 — one full payload: immediate prefix, distinct visual speeds, ≤60-code-unit tail and fixed deadline; reduced motion/huge text immediate")

    val running=reveal()
    val first="а".repeat(301)
    val final=first+"б".repeat(321)
    val t=1_000L
    var idx=running.project(first,t,ReplyRevealSpeed.SLOW)
    check(idx in 1 until first.length)
    // Same view-owned reveal transfers to saved paragraph; appending
    // real bytes at completion cannot grant it a new timeout budget.
    val finishAt=t+500
    check(running.project(final,finishAt,ReplyRevealSpeed.SLOW) in idx..final.length)
    idx=running.project(final,t+SmoothReplyReveal.MAX_DELAY_MS-1,ReplyRevealSpeed.SLOW)
    check(idx<=final.length)
    check(running.project(final,t+SmoothReplyReveal.MAX_DELAY_MS,ReplyRevealSpeed.SLOW)==final.length)
    val beforeCancel=running.project(final+"в".repeat(81),t+900,ReplyRevealSpeed.SLOW)
    check(beforeCancel<final.length+81)
    check(running.project(final,t+902,null)==final.length&&!running.hasPending)
    running.clear();check(running.shownText().isEmpty()&&!running.hasPending)
    check(running.project("новый чат",t+920,ReplyRevealSpeed.SLOW)=="новый чат".length)
    check(running.shownText()=="новый чат")
    check(running.project("rewritten",t+930,ReplyRevealSpeed.SLOW)==9)
    println("PASS 4 — fresh burst/terminal handoff keeps the absolute deadline; no replay on cancellation, superseded view, or corrected output")

    val multilingual="а́ 👩🏽‍🚀 👨‍👩‍👧‍👦 🇷🇺 🇨🇳 é a️\r\n".repeat(11)
    val unicode=reveal()
    (0L..700L step 11).forEach{time->
        val through=unicode.project(multilingual,time,ReplyRevealSpeed.NORMAL)
        check(isBoundary(multilingual,through)) {"Split grapheme at $through"}
        val pref=unicode.shownText()
        check(pref.lastOrNull()?.isHighSurrogate()!=true)
        check(multilingual.startsWith(pref))
    }
    check(unicode.shownText()==multilingual)
    val joined=reveal()
    val prefix="x".repeat(74)+"🇷"
    check(joined.project(prefix,100L,null)==prefix.length)
    val appended=prefix+"🇺 é 👩🏽‍🚀".repeat(37)
    val next=joined.project(appended,102L,ReplyRevealSpeed.SLOW)
    check(isBoundary(appended,next)&&next>=prefix.length)
    // Extra fallback protects a surrogate even if platform segmentation fails.
    val surrogate=SmoothReplyReveal{_,at->at}
    val awkward="x".repeat(13)+"🐈"+"x".repeat(40)
    val cut=surrogate.project(awkward,0L,ReplyRevealSpeed.SLOW)
    check(cut==15&&isBoundary(awkward,cut))
    println("PASS 5 — UTF-16 and cluster-safe advance: Cyrillic accents, ZWJ + skin tone, regional flags, CRLF and surrogate fallback")
}
