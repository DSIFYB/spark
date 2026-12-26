package dev.lumen.chat

fun main() {
    val own=listOf(ChatMessage("system","GLOBAL\nPROJECT\nSELECTED","system",0),
        ChatMessage("user","own memory","memory",0),ChatMessage("assistant","prior"),ChatMessage("user","actual task"))
    val baseline=PreparedContext(own,own.sumOf(ContextBuilder::estimate),0,"")
    val chat=SparkHarnessInstructions.chat(baseline,8192,true,true,true)
    check(chat.messages.first().text.startsWith(own.first().text+"\n\n"))
    check(chat.messages.drop(1)==own.drop(1) && baseline.messages==own)
    check("actual tool results" in chat.messages.first().text && "file protocol" in chat.messages.first().text)
    check("past messages" in chat.messages.first().text)
    check(chat.estimatedTokens==chat.messages.sumOf(ContextBuilder::estimate))
    // Need to preserve full existing context exactly: no hint on a tight budget.
    check(SparkHarnessInstructions.chat(baseline,baseline.estimatedTokens,true,true,true)===baseline)
    val noSystem=PreparedContext(listOf(own.last()),ContextBuilder.estimate(own.last()),0,"")
    val temp=SparkHarnessInstructions.chat(noSystem,8192,false,false,false)
    check(temp.messages.first().role=="system" && temp.messages.last()==own.last())
    check(!temp.messages.first().text.contains("actual tool results")&&!temp.messages.first().text.contains("past messages"))
    check("GLOBAL" !in temp.messages.first().text && "own memory" !in temp.messages.first().text)
    val selectedLong=own.first().copy(text="custom ".repeat(440))
    val longContext=baseline.copy(messages=listOf(selectedLong)+own.drop(1),estimatedTokens=ContextBuilder.estimate(selectedLong)+own.drop(1).sumOf(ContextBuilder::estimate))
    check(SparkHarnessInstructions.chat(longContext,2048,false,false,false)===longContext)
    val work=listOf(RequestMessage("system","Return ONLY strict JSON"),RequestMessage("user","{task, evidence, receipts}"))
    for(phase in SparkHarnessInstructions.WorkPhase.values()){
        val decorated=SparkHarnessInstructions.work(work,phase,2048)
        check(decorated.first().text.startsWith(work.first().text+"\n\n"))
        check(decorated.drop(1)==work.drop(1))
        check(SparkHarnessInstructions.work(work,phase,work.sumOf{it.text.toByteArray().size})===work)
    }
    check("smallest valid plan" in SparkHarnessInstructions.work(work,SparkHarnessInstructions.WorkPhase.PLAN,2048)[0].text)
    check("complete usable deliverables" in SparkHarnessInstructions.work(work,SparkHarnessInstructions.WorkPhase.COMPOSE,2048)[0].text)
    check("actual tests" in SparkHarnessInstructions.work(work,SparkHarnessInstructions.WorkPhase.CODE,2048)[0].text)
    println("PASS: harness preserves complete prepared history/custom modes/scopes, budget and actual tool affordances; Work payload schemas and byte limit unchanged")
}
