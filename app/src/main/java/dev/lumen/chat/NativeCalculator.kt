package dev.lumen.chat

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Bounded Android/JNI calculator contract. Exact rationals are computed in local Rust. */
sealed interface CalculatorOutcome {
    data class Value(val numerator:String,val denominator:String,val decimal:String,val decimalExact:Boolean):CalculatorOutcome {
        /** Retains the exact rational when the decimal preview is truncated. */
        val exactFraction:String get()=if(denominator=="1")numerator else "$numerator/$denominator"
        val display:String get()=if(decimalExact)decimal else "$exactFraction ≈ $decimal"
    }
    data class Error(val code:String,val message:String,val byteOffset:Int?=null):CalculatorOutcome
}

object NativeCalculator {
    const val MAX_INPUT_BYTES=4096
    const val MAX_OUTPUT_BYTES=512
    private const val MAX_I128="170141183460469231731687303715884105727"
    private val integer=Regex("-?(?:0|[1-9][0-9]{0,38})")
    private val decimal=Regex("-?(?:0|[1-9][0-9]{0,38})(?:[.][0-9]{1,24})?")
    private val codes=setOf("empty_input","syntax","overflow","division_by_zero","domain","limit","invalid_utf8","invalid_pointer","internal","bridge_output_limit")
    private val available:Boolean by lazy(LazyThreadSafetyMode.SYNCHRONIZED){
        try{System.loadLibrary("spark_calculator_jni");true}
        catch(_:UnsatisfiedLinkError){false}
        catch(_:SecurityException){false}
    }
    fun isAvailable():Boolean=available

    /** Standard JNI byte array, NOT a Java String/modified UTF-8. */
    private external fun nativeEvaluate(input:ByteArray):ByteArray?

    private fun failure(code:String,message:String)=CalculatorOutcome.Error(code,message)
    private fun validSigned(value:String):Boolean{
        if(!integer.matches(value)||value=="-0")return false
        val magnitude=value.removePrefix("-")
        return magnitude.length<MAX_I128.length||magnitude.length==MAX_I128.length&&magnitude<=MAX_I128
    }
    private fun reply(decoded:String):CalculatorOutcome {
        val obj=try{JSONObject(decoded)}catch(_:Exception){return failure("bridge_protocol","Native calculator returned invalid JSON.")}
        val ok=obj.opt("ok") as? Boolean ?:return failure("bridge_protocol","Native calculator returned an invalid response.")
        if(ok){
            val n=obj.opt("numerator") as? String ?:return failure("bridge_protocol","Missing exact numerator.")
            val d=obj.opt("denominator") as? String ?:return failure("bridge_protocol","Missing exact denominator.")
            val shown=obj.opt("decimal") as? String ?:return failure("bridge_protocol","Missing decimal preview.")
            val exact=obj.opt("decimal_exact") as? Boolean ?:return failure("bridge_protocol","Missing decimal accuracy flag.")
            if(obj.opt("arithmetic")!="bounded_exact_rational"||!validSigned(n)||!validSigned(d)||d.startsWith('-')||d=="0"||
                !decimal.matches(shown)||(d=="1"&&!exact))return failure("bridge_protocol","Native calculator returned malformed numbers.")
            return CalculatorOutcome.Value(n,d,shown,exact)
        }
        val error=obj.optJSONObject("error") ?:return failure("bridge_protocol","Missing native error.")
        val code=error.opt("code") as? String ?:return failure("bridge_protocol","Missing native error code.")
        val message=error.opt("message") as? String ?:return failure("bridge_protocol","Missing native error message.")
        if(code !in codes||message.length !in 1..200||message.any{it.isISOControl()})return failure("bridge_protocol","Malformed native error.")
        val raw=error.opt("byte_offset")
        val position=if(raw==null||raw==JSONObject.NULL)null else {
            val number=raw as? Number ?:return failure("bridge_protocol","Invalid native error position.")
            val x=number.toDouble()
            if(!x.isFinite()||x%1.0!=0.0||x<0||x>MAX_INPUT_BYTES)return failure("bridge_protocol","Invalid native error position.")
            x.toInt()
        }
        return CalculatorOutcome.Error(code,message,position)
    }

    /** Returns typed safe result; never echoes expressions or calls an API. */
    fun evaluate(expression:String):CalculatorOutcome {
        // Every valid UTF-8 string requires at least its count of UTF-16 code units in bytes.
        if(expression.length>MAX_INPUT_BYTES)return failure("limit","Expression exceeds 4096 UTF-8 bytes.")
        val encoded=try{
            val b=Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(expression))
            if(b.remaining()>MAX_INPUT_BYTES)return failure("limit","Expression exceeds 4096 UTF-8 bytes.")
            ByteArray(b.remaining()).also{b.get(it)}
        }catch(_:CharacterCodingException){return failure("invalid_utf8","Input contains invalid Unicode.")}
        if(!available)return failure("native_unavailable","Local Rust calculator is not available on this device.")
        val output=try{nativeEvaluate(encoded)}catch(_:UnsatisfiedLinkError){return failure("native_unavailable","Local Rust calculator is unavailable.")}
            catch(_:RuntimeException){return failure("bridge_protocol","Native calculator call failed.")}
        if(output==null||output.size !in 1..MAX_OUTPUT_BYTES)return failure("bridge_protocol","Native calculator returned an invalid response size.")
        val decoded=try{Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(output)).toString()}
            catch(_:CharacterCodingException){return failure("bridge_protocol","Native calculator returned invalid UTF-8.")}
        return reply(decoded)
    }
}
