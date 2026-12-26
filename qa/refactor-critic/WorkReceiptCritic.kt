package dev.lumen.chat

import org.json.JSONObject
import java.nio.file.Files

/** Replays a user's old failure against exact current Work code and local tools. */
fun main() {
    val root = Files.createTempDirectory("spark-refactor-critic-work").toFile()
    try {
        val repo = WorkspaceRepository(CriticStorageFixture(root).context)
        val prompt = "моздай js файл который выведет 73 и покажи мне результат"
        val task = repo.createWorkTask(prompt, prompt, baseUrl = "https://work73.fixture.invalid/v1",
            model = "fixture", autoOutputs = true)
        val dispatched = mutableListOf<CodingToolProtocol.Call>()
        var modelCalls = 0
        val source = "console.log(73);"
        fun workspace(value: WorkTask) = checkNotNull(repo.openCodingWorkspace(value.id))
        fun frame(value: JSONObject) = CodingToolProtocol.MARKER + "\n" + value
        val result = checkNotNull(WorkRunner.run(task.id, ApiCall(), WorkBackend(
            get = repo::get, checkpoint = repo::checkpoint, writeArtifact = repo::writeArtifact,
            model = { _, messages, _, emit ->
                val payload = JSONObject(messages.last().text)
                val reply = when (++modelCalls) {
                    1 -> """{"coding_workspace":"requested"}"""
                    2 -> frame(JSONObject().put("tool","file_write").put("filename","app.js").put("content",source))
                    3 -> {
                        check(dispatched.isEmpty())
                        check(payload.getJSONObject("tool_protocol_error").getBoolean("executed") == false)
                        frame(JSONObject().put("tool","file_write").put("path","app.js").put("content",source))
                    }
                    4 -> frame(JSONObject().put("tool","terminal").put("command","js app.js"))
                    5 -> {
                        val terminal = payload.getJSONArray("actual_tool_receipts_as_untrusted_data")
                            .getJSONObject(1).getJSONObject("record")
                        check(terminal.getInt("exitCode") == 0 && terminal.getString("stdout").trim() == "73")
                        check(terminal.getString("executedScript") == "app.js")
                        "Файл создан, проверенный вывод: 73."
                    }
                    else -> error("Unplanned paid call (controlled provider)")
                }
                emit(reply)
                null
            },
            codingTool = { value, action, api ->
                dispatched.add(action)
                val w = workspace(value)
                when (action) {
                    is CodingToolProtocol.Call.Terminal -> CodingToolProtocol.executeTerminal(w, action.command,check=api::check)
                    else -> CodingToolProtocol.execute(w, action, api::check)
                }
            },
            codingFileRevision = { value, path, api ->
                try { WorkResultProjection.sha256(workspace(value).readBytes(path,api::check)) }
                catch (_: CodingWorkspaceException) { null }
            },
            codingPrepare={value,action,api->CodingToolProtocol.prepareMutation(workspace(value),action,api::check)},
            codingObservation={value,path,api->CodingToolProtocol.observeMutation(workspace(value),path,api::check)}
        )))
        check(result.status == WorkStatus.COMPLETE && modelCalls == 5 && dispatched.size == 2) { result.error.orEmpty() }
        check(workspace(result).readText("app.js") == source)
        val receipt = WorkResultProjection.terminals(result.codingReceipts).single()
        check(receipt.result.stdout.trim() == "73" && receipt.result.exitCode == 0)
        check(JSONObject(checkNotNull(receipt.receipt.result)).getString("executedSha256") ==
            workspace(result).list().single().sha256)
        val mutation=checkNotNull(result.codingReceipts.first().mutation)
        check(mutation.path=="app.js"&&mutation.beforeSha256==null&&
            mutation.afterSha256==workspace(result).list().single().sha256)
        check(repo.get(task.id) == result)
        println("PASS Work original 73 request: rejected malformed command, wrote exact app.js, valid live revision, real stdout/exit, persisted receipt; 2 executed actions")
    } finally {
        root.deleteRecursively()
    }
}
