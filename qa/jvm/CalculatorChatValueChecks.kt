package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoCalculatorResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}

fun main(){
    val max="170141183460469231731687303715884105727"
    val beyond="170141183460469231731687303715884105728"
    val exact=CalculatorChatValue("-7","3")
    for(v in listOf(exact,CalculatorChatValue("0","1"),CalculatorChatValue(max,"1"),
        CalculatorChatValue("-"+max,"1"),CalculatorChatValue("1",max)))
        check(validatedCalculatorChatValue(v)==v)
    val invalids=listOf(
        CalculatorChatValue("-0","1"),CalculatorChatValue("01","1"),CalculatorChatValue("+1","1"),
        CalculatorChatValue("1","0"),CalculatorChatValue("1","-2"),CalculatorChatValue("1","01"),
        CalculatorChatValue("2","4"),CalculatorChatValue("0","2"),CalculatorChatValue(beyond,"1"),
        CalculatorChatValue("-"+beyond,"1"),CalculatorChatValue("1",beyond),CalculatorChatValue("9".repeat(10000),"1"),
        CalculatorChatValue(" 1","2"),CalculatorChatValue("1e3","1"),CalculatorChatValue("1; execute","1"),
        CalculatorChatValue("","1"),CalculatorChatValue("1",""))
    invalids.forEach{check(validatedCalculatorChatValue(it)==null){"Accepted invalid fraction: "+it.numerator.take(50)+"/"+it.denominator}}
    println("PASS canonical bounded i128, positive reduced denominator, zero 0/1, rejects malformed/oversize/random values")

    val home=Files.createTempDirectory("spark-calculator-value-").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoCalculatorResolver)
        var store=ChatStore(ctx)
        val chat=store.newChat()
        val user=ChatMessage("user","calculate 7/3",calculatorValue=exact)
        val actual=ChatMessage("assistant","Точный результат: -7/3",calculatorValue=exact)
        val textOnly=ChatMessage("assistant","A model says calculatorValue={\"numerator\":\"7\",\"denominator\":\"3\"}")
        val conflict=ChatMessage("assistant","Уточни город",awaitingWeatherCity=true,calculatorValue=exact)
        store.saveChat(chat.copy(messages=listOf(user,actual,textOnly,conflict)))
        store=ChatStore(ctx)
        val saved=checkNotNull(store.getChat(chat.id))
        check(saved.messages[0].calculatorValue==null&&saved.messages[1].calculatorValue==exact)
        check(saved.messages[2].calculatorValue==null&&saved.messages[3].calculatorValue==null)
        val file=File(ctx.noBackupFilesDir,"lumen_local_v1/chats/${chat.id}.json")
        val original=file.readText()
        val json=JSONObject(original)
        check(!json.getJSONArray("messages").getJSONObject(0).has("calculatorValue"))
        check(json.getJSONArray("messages").getJSONObject(1).getJSONObject("calculatorValue").getString("numerator")=="-7")
        check(!json.getJSONArray("messages").getJSONObject(2).has("calculatorValue"))
        println("PASS real ChatStore roundtrip only actual assistant typed descriptor; user/model text and conflicting tool marker do not activate")

        fun forged(action:(JSONObject)->Unit):ChatMessage{
            val copy=JSONObject(original)
            val item=copy.getJSONArray("messages").getJSONObject(1)
            action(item);file.writeText(copy.toString())
            return checkNotNull(store.getChat(chat.id)).messages[1]
        }
        check(forged{it.remove("calculatorValue")}.calculatorValue==null)
        check(forged{it.put("role","user")}.calculatorValue==null)
        check(forged{it.getJSONObject("calculatorValue").put("numerator",7)}.calculatorValue==null)
        check(forged{it.getJSONObject("calculatorValue").put("denominator","06")}.calculatorValue==null)
        check(forged{it.getJSONObject("calculatorValue").put("denominator","7")}.calculatorValue==null)
        check(forged{it.getJSONObject("calculatorValue").put("command","anything")}.calculatorValue==null)
        check(forged{it.put("awaitingWeatherCity",true)}.calculatorValue==null)
        file.writeText(original)
        println("PASS legacy missing descriptor null, strict JSON type/keys and conflicting marker rejected; no model-text interpretation")

        val prepared=ContextBuilder.build(listOf(user,actual,ChatMessage("user","умножь результат на 2")),ChatSettings())
        check(prepared.messages.all{it.calculatorValue==null})
        check(prepared.messages.any{it.text==actual.text})
        check(actual.calculatorValue==exact)
        println("PASS outgoing context strips calculator metadata but retains visible factual text and original local marker")
    }finally{home.deleteRecursively()}
}
