package android.os

import java.util.concurrent.ConcurrentLinkedQueue
class Looper private constructor(){
    companion object{@JvmStatic fun getMainLooper()=Looper()}
}
class Handler(looper:Looper){
    private val callbacks=ConcurrentLinkedQueue<Runnable>()
    init{all.add(this)}
    fun post(task:Runnable):Boolean=callbacks.add(task)
    fun removeCallbacksAndMessages(token:Any?){callbacks.clear()}
    companion object{
        private val all=mutableListOf<Handler>()
        fun drain(){all.toList().forEach{while(true){(it.callbacks.poll()?:break).run()}}}
    }
}
