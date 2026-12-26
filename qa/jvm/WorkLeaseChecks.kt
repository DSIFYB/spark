package dev.lumen.chat

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

fun main(){
    val work=Any();val editor=Any()
    check(!WorkExecutionLease.isBusy())
    check(!WorkExecutionLease.tryAcquireWork(work){false})
    check(!WorkExecutionLease.tryAcquireEditor(editor){false})
    check(WorkExecutionLease.tryAcquireWork(work){true})
    check(WorkExecutionLease.isBusy()&&!WorkExecutionLease.tryAcquireEditor(editor){true})
    check(WorkExecutionLease.whileFree{error("Arena reservation while Work") }==null)
    check(WorkExecutionLease.whileChatAllowed{"chat"}=="chat")
    check(!WorkExecutionLease.tryAcquireWork(Any()){true})
    WorkExecutionLease.releaseWork(Any());check(WorkExecutionLease.isBusy())
    WorkExecutionLease.releaseWork(work);check(!WorkExecutionLease.isBusy())
    check(WorkExecutionLease.tryAcquireEditor(editor){true})
    check(!WorkExecutionLease.tryAcquireWork(work){true}&&WorkExecutionLease.whileFree{"chat"}==null)
    check(WorkExecutionLease.isEditorBusy()&&WorkExecutionLease.whileChatAllowed{error("editor must exclude Chat")}==null)
    WorkExecutionLease.releaseEditor(editor);check(WorkExecutionLease.whileFree{"chat"}=="chat")
    val pool=Executors.newFixedThreadPool(2)
    try{
        repeat(50){
            val go=CountDownLatch(1)
            val chat=AtomicBoolean(false)
            val token=Any()
            val f1=pool.submit<Boolean>{
                check(go.await(5,TimeUnit.SECONDS))
                WorkExecutionLease.whileChatAllowed{chat.set(true);true}==true
            }
            val f2=pool.submit<Boolean>{
                check(go.await(5,TimeUnit.SECONDS))
                WorkExecutionLease.tryAcquireWork(token){true}
            }
            go.countDown()
            val acceptedChat=f1.get(5,TimeUnit.SECONDS)
            val acceptedWork=f2.get(5,TimeUnit.SECONDS)
            check(acceptedChat&&acceptedWork&&chat.get())
            check(WorkExecutionLease.whileFree{error("Arena while Work")}==null)
            if(acceptedWork)WorkExecutionLease.releaseWork(token)
            check(!WorkExecutionLease.isBusy())
        }
        repeat(50){
            val go=CountDownLatch(1)
            val chat=AtomicBoolean(false)
            val token=Any()
            val f1=pool.submit<Boolean>{
                check(go.await(5,TimeUnit.SECONDS))
                WorkExecutionLease.whileChatAllowed{chat.set(true);true}==true
            }
            val f2=pool.submit<Boolean>{
                check(go.await(5,TimeUnit.SECONDS))
                WorkExecutionLease.tryAcquireEditor(token){!chat.get()}
            }
            go.countDown()
            val acceptedChat=f1.get(5,TimeUnit.SECONDS)
            val acceptedEditor=f2.get(5,TimeUnit.SECONDS)
            check(acceptedChat!=acceptedEditor)
            if(acceptedEditor)WorkExecutionLease.releaseEditor(token)
            check(!WorkExecutionLease.isBusy())
        }
    }finally{pool.shutdownNow()}
    println("PASS: real Work/Editor lease, exact token release; 50 Chat/Work reservation races both accepted, 50 Chat/editor races one winner")
}
