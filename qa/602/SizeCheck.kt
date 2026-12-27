package dev.lumen.chat
import java.lang.management.ManagementFactory

@Volatile private var sink=0
private fun baseline(s:String)=s.toByteArray().size
private fun test(s:String)=check(Utf8Size.bytes(s)==baseline(s))
fun main(args:Array<String>){
    val loaded=Utf8Size::class.java.getDeclaredField("loaded").apply{isAccessible=true}
    check(loaded.getBoolean(null)==args.single().toBoolean())
    val random=kotlin.random.Random(602)
    repeat(1000){i->
        test(String(CharArray(if(i<5)4094+i else random.nextInt(12500)){random.nextInt(65536).toChar()}))
    }
    test("a".repeat(1023)+"😀"+"\u0000".repeat(4096))
    test("Я".repeat(4096)+"\ud800")
    val text="Отчёт 42 😀\n".repeat(16666)
    test(text)
    val bean=ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    repeat(40){sink=baseline(text);sink=Utf8Size.bytes(text)}
    val id=Thread.currentThread().id
    val a=bean.getThreadAllocatedBytes(id)
    repeat(100){sink=baseline(text)}
    val b=bean.getThreadAllocatedBytes(id)
    repeat(100){sink=Utf8Size.bytes(text)}
    val c=bean.getThreadAllocatedBytes(id)
    println("PASS 1003 cases, native="+args.single()+", UTF16="+text.length+", Java heap allocated bytes/call baseline="+(b-a)/100+" new="+(c-b)/100)
    check(b>a&&c-b<(b-a)/10)
}
