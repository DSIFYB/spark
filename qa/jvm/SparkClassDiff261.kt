import java.util.zip.ZipFile
import org.jetbrains.org.objectweb.asm.*
fun canonical(bytes:ByteArray):ByteArray {
 val writer=ClassWriter(0)
 val visitor=object:ClassVisitor(Opcodes.ASM9,writer){
   override fun visitAnnotation(descriptor:String, visible:Boolean):AnnotationVisitor? =
     if(descriptor=="Lkotlin/jvm/internal/SourceDebugExtension;") null else super.visitAnnotation(descriptor,visible)
 }
 ClassReader(bytes).accept(visitor,ClassReader.SKIP_DEBUG)
 return writer.toByteArray()
}
fun main(args:Array<String>){
 ZipFile(args[0]).use { before->ZipFile(args[1]).use { after->
  val a=before.entries().asSequence().map{it.name}.toSet()
  val b=after.entries().asSequence().map{it.name}.toSet()
  check(a==b)
  val changed=a.sorted().filter{n->!before.getInputStream(before.getEntry(n)).readBytes().contentEquals(after.getInputStream(after.getEntry(n)).readBytes())}
  println("JAR entries ${a.size}, raw changed ${changed.size}: ${changed.joinToString()}")
  val semantic=changed.filter{n->
   val x=before.getInputStream(before.getEntry(n)).readBytes(); val y=after.getInputStream(after.getEntry(n)).readBytes()
   n.endsWith(".class").not() || !canonical(x).contentEquals(canonical(y))
  }
  println("Excluding JVM debug and Kotlin SourceDebugExtension, changed ${semantic.size}: ${semantic.joinToString()}")
  check(semantic==listOf("dev/lumen/chat/StructuredDocx.class"))
  println("PASS other compiled classes byte-identical after excluding debug metadata; only Word serializer semantics changed.")
 }}
}
