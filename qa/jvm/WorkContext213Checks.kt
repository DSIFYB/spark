package dev.lumen.chat

import java.nio.file.Files

fun main(){
    val temp=Files.createTempDirectory("spark213-work-ui-").toFile()
    try{
        val workspace=CodingWorkspace(temp,"11111111-2222-4333-8444-555555555555")
        val unrelated=CodingWorkspace(temp,"11111111-2222-4333-8444-555555555556")
        // Real nested workspace data and exact version/digest survive UI projection.
        val root=workspace.write("README.md","hello")
        val source=workspace.write("src/app.js","console.log(100);")
        val nested=workspace.write("src/utils/app.js","console.log(42);")
        unrelated.write("other.txt","other chat")
        val tree=WorkContextProjection.tree(workspace.list())
        check(tree.map{it.name}==listOf("src","README.md"))
        val src=tree.first()
        check(src.file==null&&src.fileCount==2)
        check(src.children.map{it.name}==listOf("utils","app.js"))
        check(src.children.first().children.single().file==nested)
        check(src.children[1].file==source&&tree[1].file==root)
        check(tree.sumOf{it.fileCount}==3&&workspace.readBytes(source.path).contentEquals("console.log(100);".toByteArray()))
        check(tree.none{it.path=="other.txt"})
        check(WorkContextProjection.tree(emptyList()).isEmpty())
        println("PASS 1 — actual scoped workspace files, folder counts, nested duplicate names keep original path/size/hash; no cross-chat paths")

        val prompt="Calculate"
        val file="Задача: 100"
        val addendum="🙂"
        val expected=(prompt.toByteArray().size+file.toByteArray().size+addendum.toByteArray().size+2L)/3L
        check(WorkContextProjection.inputTokenEstimate(prompt,listOf(file),listOf(addendum))==expected)
        check(WorkContextProjection.inputTokenEstimate("",emptyList())==0L)
        val output="100\n200\n300\n400\n"
        val shown=WorkContextProjection.preview(output)
        check(shown.shortened&&shown.text=="100\n200\n300")
        check(WorkContextProjection.preview("100\n").let{it.text=="100"&&!it.shortened})
        check(WorkContextProjection.preview("a🙂",1,2).let{it.text=="a"&&it.shortened})
        check(WorkContextProjection.preview("",1,1).let{it.text.isEmpty()&&!it.shortened})
        check(output=="100\n200\n300\n400\n")
        println("PASS 2 — truthful UTF-8 input-only estimate, short exact output unchanged, bounded multiline/Unicode preview, explicit expansion required for omitted output")
    }finally{temp.deleteRecursively()}
}
