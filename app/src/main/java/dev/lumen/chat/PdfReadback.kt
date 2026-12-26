package dev.lumen.chat

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBufferedFileInputStream
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/** Independent, bounded structural read-back of Spark's generated PDFs.
 * PDFBox-Android opens the recorded file (not PdfDocument's in-memory pages).
 * It verifies page count and readable, meaningful content streams; it is not
 * a visual regression test and does not infer a complete Unicode text map. */
internal object PdfReadback {
    private const val MAX_FILE=16_777_216L
    private const val MAX_PAGES=150
    private const val MAX_PAGE_BYTES=4*1024*1024
    private const val MAX_STREAM_BYTES=64L*1024*1024
    private const val MAX_TOKENS=600_000
    private val paths=setOf("m","l","re","c","v","y","h")
    private val paintsPath=setOf("S","s","f","F","f*","B","B*","b","b*")

    fun verify(file:File,expectedPages:Int?=null):Int{
        require(file.isFile&&file.length() in 12..MAX_FILE){"Некорректный объём PDF"}
        require(expectedPages==null||expectedPages in 1..MAX_PAGES)
        RandomAccessFile(file,"r").use{input->
            val length=input.length();val head=ByteArray(5);input.readFully(head)
            val tail=ByteArray(minOf(1024L,length).toInt());input.seek(length-tail.size);input.readFully(tail)
            require(String(head,Charsets.US_ASCII)=="%PDF-"&&String(tail,Charsets.US_ASCII).trimEnd().endsWith("%%EOF")){"PDF не прошёл проверку записанного файла"}
        }
        val config=MemoryUsageSetting.setupMixed(8L*1024*1024,MAX_STREAM_BYTES).setTempDir(file.absoluteFile.parentFile)
        val source=RandomAccessBufferedFileInputStream(file)
        val scratch=try{ScratchFile(config)}catch(e:Exception){source.close();throw e}
        var transferred=false
        try{
            val parser=PDFParser(source,scratch)
            parser.isLenient=false
            parser.parse()
            val doc=parser.pdDocument
            transferred=true // PDDocument owns the source and scratch file.
            doc.use{
                require(!doc.isEncrypted){"Записанный PDF неожиданно зашифрован"}
                val declared=doc.numberOfPages
                require(declared in 1..MAX_PAGES&&(expectedPages==null||declared==expectedPages)){"Количество записанных страниц PDF не совпадает с планом"}
                var actual=0;var total=0L
                for(page in doc.pages){
                    check(!Thread.currentThread().isInterrupted){"Проверка PDF остановлена"}
                    require(++actual<=declared){"Некорректное дерево страниц PDF"}
                    val box=page.mediaBox
                    require(box.width.isFinite()&&box.height.isFinite()&&box.width in 1f..20_000f&&box.height in 1f..20_000f){"Некорректный размер страницы PDF"}
                    require(page.hasContents()){ "В записанной странице PDF нет содержимого" }
                    val output=ByteArrayOutputStream();val buffer=ByteArray(8192)
                    page.contents.use{input->
                        while(true){
                            check(!Thread.currentThread().isInterrupted){"Проверка PDF остановлена"}
                            val n=input.read(buffer);if(n<0)break
                            if(n==0){val one=input.read();if(one<0)break;require(output.size()<MAX_PAGE_BYTES&&total<MAX_STREAM_BYTES);output.write(one);total++;continue}
                            total+=n;require(output.size()+n<=MAX_PAGE_BYTES&&total<=MAX_STREAM_BYTES){"Слишком большой поток страницы PDF"}
                            output.write(buffer,0,n)
                        }
                    }
                    require(output.size()>0){"Пустая записанная страница PDF"}
                    val tokens=PDFStreamParser(output.toByteArray())
                    var tokenCount=0;var paints=false;var path=false;var operand:Any?=null
                    while(true){
                        val token=tokens.parseNextToken()?:break
                        require(++tokenCount<=MAX_TOKENS){"Слишком сложная страница PDF"}
                        if(tokenCount%2048==0)check(!Thread.currentThread().isInterrupted){"Проверка PDF остановлена"}
                        if(token is Operator){
                            when(val op=token.name){
                                "Tj","'","\""->if((operand as? COSString)?.bytes?.isNotEmpty()==true)paints=true
                                "TJ"->if((operand as? COSArray)?.any{it is COSString&&it.bytes.isNotEmpty()}==true)paints=true
                                "Do"->if(operand is COSName&&page.resources?.getXObject(operand)!=null)paints=true
                                "sh"->if(operand is COSName&&page.resources?.getShading(operand)!=null)paints=true
                                "BI"->if(token.imageData?.isNotEmpty()==true)paints=true
                                in paths->path=true
                                in paintsPath->{paints=paints||path;path=false}
                                "n"->path=false
                            }
                            operand=null
                        }else operand=token
                    }
                    require(paints){"Страница PDF не содержит операций отрисовки"}
                }
                require(actual==declared){"Потеряны страницы PDF"}
                return actual
            }
        }finally{
            if(!transferred){runCatching{scratch.close()};runCatching{source.close()}}
        }
    }
}
