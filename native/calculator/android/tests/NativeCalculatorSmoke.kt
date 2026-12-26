package dev.lumen.chat

import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Host JVM + actual compiled JNI/Rust. No Android emulator or API. */
fun main(args:Array<String>){
    if(args.contains("--missing")){
        check(!NativeCalculator.isAvailable())
        check((NativeCalculator.evaluate("2+2") as CalculatorOutcome.Error).code=="native_unavailable")
        println("PASS: missing binary is explicit; no fake fallback")
        return
    }
    check(NativeCalculator.isAvailable())
    fun value(expr:String)=NativeCalculator.evaluate(expr) as CalculatorOutcome.Value
    fun error(expr:String,code:String){check((NativeCalculator.evaluate(expr) as CalculatorOutcome.Error).code==code){expr}}
    val third=value("1/3");check(third.numerator=="1"&&third.denominator=="3"&&!third.decimalExact&&third.display.startsWith("1/3 ≈"))
    val tenth=value("0.1+0.2");check(tenth.numerator=="3"&&tenth.denominator=="10"&&tenth.decimal=="0.3"&&tenth.decimalExact)
    check(value("−4 × (3 ÷ 2)").decimal=="-6")
    check(value("3,5 * 2").decimal=="7")
    check(value("2^3^2").decimal=="512")
    error("1/0","division_by_zero");error("0^0","domain");error("1e39","overflow");error("","empty_input");error("sin(1)","syntax")
    error("\uD800","invalid_utf8");error("1".repeat(4097),"limit");error("🌙".repeat(1025),"limit")
    // Test the C JNI boundary directly with malformed/oversize input that bypasses
    // Kotlin's strict encoder; reflection is confined to this host smoke harness.
    val native=NativeCalculator::class.java.getDeclaredMethod("nativeEvaluate",ByteArray::class.java).apply{isAccessible=true}
    fun nativeError(bytes:ByteArray?,expected:String){
        val result=native.invoke(NativeCalculator,bytes as Any?) as ByteArray
        check(result.size in 1..NativeCalculator.MAX_OUTPUT_BYTES)
        check(JSONObject(result.toString(Charsets.UTF_8)).getJSONObject("error").getString("code")==expected)
    }
    nativeError(byteArrayOf(0xFF.toByte()),"invalid_utf8");nativeError(ByteArray(4097),"limit");nativeError(null,"invalid_pointer")
    val pool=Executors.newFixedThreadPool(4)
    try{
        val jobs=(1..400).map{i->pool.submit<Boolean>{value("($i+1)/2").numerator.toLong()*2==(i+1L)*value("($i+1)/2").denominator.toLong()}}
        jobs.forEach{check(it.get(10,TimeUnit.SECONDS))}
    }finally{pool.shutdownNow()}
    println("PASS: real host JNI + Rust, strict UTF-8, direct JNI malformed/oversize/null input, typed exact values/errors, 400 concurrent calls")
}
