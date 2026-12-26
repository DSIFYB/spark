package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Same entry point on 4.0.4 and candidate; file-backed fixture does not hold a
 * second wire body in the test transport's heap. No actual network. */
private class HeapResponse(url:URL,private val file:File,private val declared:Boolean):HttpURLConnection(url){
    override fun connect()=Unit
    override fun disconnect()=Unit
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getHeaderField(name:String)=if(name.equals("content-type",true))"application/json" else null
    override fun getContentLengthLong()=if(declared)file.length() else -1L
    override fun getInputStream()=file.inputStream()
    override fun getOutputStream()=ByteArrayOutputStream()
}
fun main(args:Array<String>){
    val file=File(args[0]);val expected=args[1]
    val prompt="Нарисуй уютный домик у лесного озера с тёплым вечерним светом и маленькой лодкой на спокойной воде"
    check(prompt.split(' ').size in 15..20)
    val brief=checkNotNull(SparkImageIntent.brief(prompt));var calls=0
    val result=try{TookenImageClient.generate(SparkImageConnection(SparkImageModel.SUNBURST,"fixture-only-key"),brief,ApiCall()){url->
        calls++;HeapResponse(url,file,args.getOrNull(2)!="chunked")
    }}catch(e:SparkImageFailure){
        check(args.getOrNull(3)=="memory-fail"&&e.code=="image_memory"&&calls==1){"Unexpected response failure"}
        println("PASS bounded response memory exhaustion becomes honest typed error, one mock POST")
        return
    }
    check(args.getOrNull(3)!="memory-fail")
    check(calls==1&&SparkImagePng.inspect(result)==(1800 to 1100)&&SparkImagePng.sha256(result)==expected)
    println("PASS ${result.size} bytes, exact SHA, one mock generation POST")
}
