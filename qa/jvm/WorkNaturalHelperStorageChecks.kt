package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import org.json.JSONObject

private object NoNaturalHelperResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}

fun main(){
    val endpoint="https://lachuga.shop/api/llm/v1"
    fun task(prompt:String,choices:List<String> = listOf("","high","xhigh"),model:String="gpt-6.2-sol",addenda:List<WorkAddendum> = emptyList())=
        WorkTask(title="Fixture",prompt=prompt,baseUrl=endpoint,model=model,reasoning="high",autoOutputs=true,helperAvailableEfforts=choices,addenda=addenda)
    fun parsed(text:String,level:String,assignment:String){
        val actual=WorkHelperIntent.resolve(task(text))
        check(actual==WorkHelperRequest(assignment,level)){"Unexpected helper parsing: $text -> $actual"}
    }
    parsed("Создай PDF о воде и подключи агента уровня xhigh, дай ему задачу: проверить факты","xhigh","проверить факты")
    parsed("Создай PDF о воде, подключи агента high, дай ему задачу проверить факты","high","проверить факты")
    parsed("Подключи агента с высоким уровнем рассуждений, дай ему задачу проверить факты","high","проверить факты")
    parsed("Подключи агента очень высокого уровня рассуждений, дай ему задачу проверить факты","xhigh","проверить факты")
    parsed("Попроси агента проверить факты","high","проверить факты")
    parsed("Подключи агента high. Дай ему задачу: проверить факты","high","проверить факты")
    val screenshot="сделай документ на 10 страниц word о мат. анализ, покажи матрицы и интегралы и задачи с ними, подключи агента high, дай ему доп. задачи"
    parsed(screenshot,"high","доп. задачи")
    check(WorkHelperIntent.mayDelegate(WorkHelperIntent.resolve(task(screenshot))!!))
    parsed("Подключи агента high. Дай ему доп. задачи","high","доп. задачи")
    parsed("Подключи агента high, дай ему доп задачи: проверить мат. анализ","high","доп задачи: проверить мат. анализ")
    parsed("Подключи агента high, дай ему дополнительные задачи: проверить формулы","high","дополнительные задачи: проверить формулы")
    parsed("Подключи агента high, дай ему задачу проверить мат. анализ и доп. упражнения","high","проверить мат. анализ и доп. упражнения")
    check(!WorkHelperIntent.mayDelegate(WorkHelperRequest("проверить факты","high")))
    check(WorkHelperIntent.explicitlyDisabled(task("Подключи агента high, дай ему доп. задачи. Не подключай агента")))
    for(raw in listOf(
        "Переведи: «Подключи агента high, дай ему задачу проверить факты»",
        "Переведи 'Фраза\nподключи агента high, дай ему задачу: X\nподсказка'",
        "Пример команды:\nподключи агента high, дай ему задачу проверить факты",
        "Напиши пример команды, подключи агента high, дай ему задачу проверить факты",
        "Покажи код: ```\nподключи агента high, дай ему задачу проверить факты\n```",
        "Скажи, что значит «проверить» и объясни работу агента",
        "Подключи агентство",
        "Не подключай агента", "Напр. подключи агента high, дай ему доп. задачи", "Переведи: «Подключи агента high, дай ему доп. задачи»"))
        check(WorkHelperIntent.resolve(task(raw))==null){"Untrusted/ordinary request activated helper: $raw"}
    check(runCatching{WorkHelperIntent.resolve(task("Подключи агента max, дай ему задачу проверить факты"))}.isFailure)
    check(runCatching{WorkHelperIntent.resolve(task("Подключи агента уровня неизвестный, дай ему задачу проверить факты"))}.isFailure)
    check(runCatching{WorkHelperIntent.resolve(task("Подключи агента high"))}.isFailure)
    check(runCatching{WorkHelperIntent.resolve(task("Подключи агента high, дай ему доп."))}.isFailure)
    check(runCatching{WorkHelperIntent.resolve(task("Подключи 2 агентов"))}.isFailure)
    println("PASS explicit standalone/conjunction/comma/next statement, Russian effort aliases, no quoted/code/example activation, unsupported or missing assignment rejected")

    val legacy=task("Подключи агента xhigh, дай ему задачу проверить факты",choices=emptyList())
    check(WorkHelperIntent.resolve(legacy)==WorkHelperRequest("проверить факты","xhigh"))
    check(runCatching{WorkHelperIntent.resolve(legacy.copy(model="unrecognized-model"))}.isFailure)
    check(WorkHelperIntent.resolve(legacy.copy(model="unrecognized-model",prompt="Подключи агента high, дай ему задачу проверить факты"))?.effort=="high")
    val ordered=task("Создай PDF",addenda=listOf(WorkAddendum(text="Подключи агента high, дай ему задачу проверить факты"),
        WorkAddendum(text="Добавь введение"),WorkAddendum(text="Подключи агента xhigh, дай ему задачу проверить формулы")))
    check(WorkHelperIntent.resolve(ordered)==WorkHelperRequest("проверить формулы","xhigh"))
    val disabled=ordered.copy(addenda=ordered.addenda+WorkAddendum(text="Не подключай агента"))
    check(WorkHelperIntent.resolve(disabled)==null&&WorkHelperIntent.explicitlyDisabled(disabled))
    println("PASS legacy same-model fixed profile only, unknown model cannot invent level, latest explicit addendum supersedes and disabling stops optional helper")

    val home=Files.createTempDirectory("spark-natural-helper-store-").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoNaturalHelperResolver)
        var repo=WorkspaceRepository(ctx)
        val t=repo.createWorkTask("Fixture","Создай PDF и подключи агента уровня xhigh, дай ему задачу проверить факты",
            baseUrl=endpoint,model="gpt-6.2-sol",reasoning="high",autoOutputs=true,helperAvailableEfforts=listOf("","high","xhigh"))
        check(!t.parallelHelper&&t.helperMemo==null&&WorkHelperIntent.resolve(t)?.effort=="xhigh")
        check(WorkspaceRepository(ctx).getWorkTask(t.id)==t)
        check(runCatching{repo.checkpoint(t.id,t.revision){it.copy(helperAvailableEfforts=listOf("","max"))}}.isFailure)
        val memo=WorkHelperMemo("a".repeat(64),"Проверенные заметки помощника")
        check(runCatching{repo.checkpoint(t.id,t.revision){it.copy(helperMemo=memo)}}.isFailure)
        var running=checkNotNull(repo.checkpoint(t.id,t.revision){it.copy(status=WorkStatus.PLANNING,modelCalls=1)})
        running=checkNotNull(repo.checkpoint(t.id,running.revision){it.copy(status=WorkStatus.RUNNING)})
        running=checkNotNull(repo.checkpoint(t.id,running.revision){it.copy(modelCalls=2)})
        check(runCatching{repo.checkpoint(t.id,running.revision){it.copy(helperMemo=WorkHelperMemo("bad","text"))}}.isFailure)
        running=checkNotNull(repo.checkpoint(t.id,running.revision){it.copy(helperMemo=memo,events=it.events+WorkEvent("Помощник завершил задачу"))})
        check(runCatching{repo.checkpoint(t.id,running.revision){it.copy(helperMemo=memo.copy(notes="overwrite"))}}.isFailure)
        repo=WorkspaceRepository(ctx);check(repo.getWorkTask(t.id)==running)
        val stopped=checkNotNull(repo.requestCancellation(t.id,running.revision))
        val amended=checkNotNull(repo.appendAddendum(t.id,stopped.revision,"Подключи агента high, дай ему задачу проверить формулы"))
        check(amended.helperMemo==memo&&amended.modelCalls==2&&WorkHelperIntent.resolve(amended)==WorkHelperRequest("проверить формулы","high"))
        val file=File(ctx.noBackupFilesDir,"spark_workspace_v1/tasks/${t.id}.json")
        val raw=JSONObject(file.readText())
        raw.remove("helperMemo");raw.remove("helperAvailableEfforts");raw.remove("helperDelegation");file.writeText(raw.toString())
        val old=repo.getWorkTask(t.id)!!
        check(old.helperMemo==null&&old.helperAvailableEfforts.isEmpty()&&old.helperDelegation==null)
        println("PASS actual durable frozen choice IDs, no implicit checkbox, memo bounded/immutable same fingerprint, stop/addendum retains cost/notes, legacy missing defaults")
    }finally{home.deleteRecursively()}
}
