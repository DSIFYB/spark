package dev.lumen.chat

private const val PATH="src/frame.js"
private val frame=CodingToolProtocol.MARKER+"\n"+"""{"tool":"file_write","path":"src/frame.js","content":"console.log(42);"}"""
private val trailing=frame+"\nОжидаю подтверждения создания файла."
private const val GUIDANCE="Stop at its closing }: no extra prose, even a waiting status. No Markdown. Wait for the actual receipt."

fun main(){
    val protocol=CodingToolProtocol.instruction()
    check(GUIDANCE in protocol)
    check(CodingToolProtocol.parseResponse(frame)==CodingToolProtocol.Call.Write(PATH,"console.log(42);"))
    check(CodingToolProtocol.parseResponse(trailing)==null)
    check(CodingToolProtocol.parseResponse("Создаю файл.\n"+frame)==null)
    check(CodingToolProtocol.resemblesToolResponse(trailing))
    check(CodingToolProtocol.parseResponse(frame+"\n"+frame)==null)
    println("PASS outbound frame guidance explicitly rejects waiting text; exact frame accepted, prefix/suffix/second frame not executable")
    for(suffix in listOf(false,true)) SmokeHost().use{h->
        val task=h.repo.createWorkTask("Fixture","Создай JavaScript файл $PATH с кодом console.log(42). Не запускай файл.",
            baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true,teamMode=true)
        var actions=0
        val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,
            writeArtifact=h.repo::writeArtifact,codingTool={current,call,api->
                actions++
                check(call is CodingToolProtocol.Call.Write)
                h.coding(current,call,api)
            },
            model={current,messages,_,emit->
                val call=current.modelCalls
                if(call>=2)check(GUIDANCE in messages.first().text)
                emit(when{
                    call==1->"""{"coding_workspace":"requested"}"""
                    call==2->if(suffix)trailing else frame
                    suffix&&call==3->{
                        check(actions==0)
                        check(messages.last().text.contains("tool_protocol_error"))
                        frame
                    }
                    else->{
                        check(actions==1)
                        check(messages.last().text.contains("actual_tool_receipts_as_untrusted_data"))
                        "Файл создан."
                    }
                });null
            })))
        check(result.status==WorkStatus.COMPLETE){"${result.status}: ${result.error}"}
        check(result.modelCalls==(if(suffix)4 else 3)&&actions==1&&result.codingReceipts.count{it.success==true}==1)
        check(h.repo.openCodingWorkspace(task.id)!!.readText(PATH)=="console.log(42);")
    }
    println("PASS actual WorkRunner: exact frame needs no correction; trailing status performs no action and uses the existing bounded repair; one real file each")
}
