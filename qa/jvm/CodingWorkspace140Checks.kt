package dev.lumen.chat

import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private fun action(value:JSONObject):CodingToolProtocol.Call=
    checkNotNull(CodingToolProtocol.parseResponse("${CodingToolProtocol.MARKER}\n$value"))
private fun tool(name:String)=JSONObject().put("tool",name)
private fun code(error:Throwable?,expected:String){check(error is CodingWorkspaceException&&error.code==expected){"Expected $expected, got ${error?.javaClass?.simpleName}: ${error?.message}"}}

fun main(){
    val tmp=Files.createTempDirectory("spark140-workspace-")
    try{
        val first=newLocalId();val second=newLocalId();val base=tmp.toFile()
        val a=CodingWorkspace(base,first);val b=CodingWorkspace(base,second)
        check(a.list().isEmpty()&&b.list().isEmpty()&&Files.list(tmp).use{it.count()}==0L)
        val path="src/решение.js";val original="// Проверка UTF-8\r\nconst n = 1;\r\nconsole.log(n);\r\n"
        val created=CodingToolProtocol.execute(a,action(tool("file_write").put("path",path).put("content",original)))
        val draft=JSONObject(created.modelData).getJSONObject("data")
        val version=draft.getString("sha256")
        check(created.ok&&version.length==64&&a.readText(path)==original)
        val reopened=CodingWorkspace(base,first)
        val listed=CodingToolProtocol.execute(reopened,action(tool("files_list").put("prefix","src")))
        check(JSONObject(listed.modelData).getJSONObject("data").getJSONArray("files").getJSONObject(0).getString("sha256")==version)
        val read=CodingToolProtocol.execute(reopened,action(tool("file_read").put("path",path).put("startLine",2).put("maxLines",1)))
        check(JSONObject(read.modelData).getJSONObject("data").getString("text")=="const n = 1;\r\n")
        val edit=action(tool("file_patch").put("path",path).put("oldText","const n = 1;").put("newText","const n = 2;").put("expectedSha256",version))
        val edited=CodingToolProtocol.execute(reopened,edit)
        check(edited.ok&&reopened.readBytes(path).contentEquals(original.replace("n = 1","n = 2").toByteArray()))
        check(JSONObject(CodingToolProtocol.execute(a,edit).modelData).getString("code")=="version_conflict")
        code(runCatching{a.write(path,"blind overwrite")}.exceptionOrNull(),"exists")
        check(b.list().isEmpty());code(runCatching{b.readText(path)}.exceptionOrNull(),"not_found")
        b.write(path,"private to the second Work conversation")
        val observed=reopened.list().single().sha256
        val ready=CountDownLatch(1);val executor=Executors.newFixedThreadPool(2)
        try{
            val candidates=(3..4).map{n->executor.submit<Boolean>{ready.await(5,TimeUnit.SECONDS);runCatching{a.patch(path,"const n = 2;","const n = $n;",observed)}.isSuccess}}
            ready.countDown();check(candidates.count{it.get(5,TimeUnit.SECONDS)}==1)
        }finally{executor.shutdownNow()}
        var checks=0
        val before=reopened.readBytes(path)
        val failed=runCatching{a.write(path,"should not commit",reopened.list().single().sha256){if(++checks>=5)throw CancellationException("stop")}}
        check(failed.exceptionOrNull() is CancellationException&&before.contentEquals(a.readBytes(path)))
        check(a.removeAfterConversationDeleted()&&a.list().isEmpty()&&b.readText(path).contains("second Work conversation"))
        println("PASS actual strict Work tool frames create/read/patch exact UTF-8, reopen same logical scope, SHA compare-and-swap, cancellation, separate Work isolation and verified deletion")

        for(unsafe in listOf("../outside.js","/absolute.js","src/../other.js","src//bad.js","src/./target.js","C:\\bad.js","bad\\file.js",".env","secrets.json","keys/private.pem","f\u202eile.js"))
            code(runCatching{b.write(unsafe,"not permitted")}.exceptionOrNull(),"unsafe_path")
        val outsider=Files.write(tmp.resolve("unrelated.txt"),"unrelated device file".toByteArray())
        val logical=tmp.resolve("spark_coding_v1").resolve(second)
        val link=Files.createSymbolicLink(logical.resolve("alias.js"),outsider)
        code(runCatching{b.readBytes("alias.js")}.exceptionOrNull(),"unsafe_path")
        code(runCatching{b.write("alias.js","not permitted")}.exceptionOrNull(),"unsafe_path");Files.delete(link)
        val linkDir=Files.createSymbolicLink(logical.resolve("aliasdir"),tmp)
        code(runCatching{b.readText("aliasdir/unrelated.txt")}.exceptionOrNull(),"unsafe_path");Files.delete(linkDir)
        val hard=Files.createLink(logical.resolve("linked.txt"),outsider)
        code(runCatching{b.readText("linked.txt")}.exceptionOrNull(),"unsafe_path");Files.delete(hard)
        check(Files.readAllBytes(outsider).toString(Charsets.UTF_8)=="unrelated device file")
        code(runCatching{b.write("large.txt","x".repeat(CodingWorkspace.MAX_FILE_BYTES+1))}.exceptionOrNull(),"file_too_large")
        b.write("huge-line.js","a".repeat(10_000));val clipped=b.read("huge-line.js")
        check(clipped.truncated&&clipped.text.length==CodingWorkspace.MAX_MODEL_READ_CHARS)
        check(b.list().none{it.path=="large.txt"})
        for(raw in listOf(
            "prose\n${CodingToolProtocol.MARKER}\n{\"tool\":\"files_list\"}",
            "${CodingToolProtocol.MARKER}\n{\"tool\":\"files_list\",\"tool\":\"file_write\"}",
            "${CodingToolProtocol.MARKER}\n{\"tool\":\"files_list\",\"extra\":\"x\"}",
            "${CodingToolProtocol.MARKER}\n{\"tool\":\"file_read\",\"path\":\"x.js\",\"startLine\":01}",
            "${CodingToolProtocol.MARKER}\n{\"tool\":\"file_write\",\"path\":\"x.js\",\"content\":\"\\uD800\"}",
            "${CodingToolProtocol.MARKER}\n{\"tool\":\"files_list\"} and then quit",
            "${CodingToolProtocol.MARKER}\n{\"tool\":\"ask_user\",\"question\":\"Какой API ключ?\",\"options\":[\"Показать\",\"Скопировать\"]}",
            "${CodingToolProtocol.MARKER}\n{\"tool\":\"ask_user\",\"question\":\"Какой формат?\",\"options\":[\"HTML\",\"html\"]}"))check(CodingToolProtocol.parseResponse(raw)==null){raw}
        check(action(tool("ask_user").put("question","Какой формат проекта?").put("options",org.json.JSONArray(listOf("HTML","JavaScript")))) is CodingToolProtocol.Call.AskUser)
        check(action(tool("terminal").put("command","ls src"))==CodingToolProtocol.Call.Terminal("ls src"))
        println("PASS rejects malformed/duplicate tool frames, unsafe options, traversal, secrets, symlinks/hardlinks, oversized file; bounded source read and permitted terminal/choice frame")
    }finally{tmp.toFile().deleteRecursively()}
}
