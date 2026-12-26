package dev.lumen.chat

import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Serializes local Chat state handoff across Activity lifetimes. A replacement
 * Activity's history read must not overtake the outgoing Activity's accepted
 * pause-time draft save. Network/import work is not run on this queue.
 */
internal object ChatUiStateQueue : Executor {
    private val worker=Executors.newSingleThreadExecutor{job->
        Thread(job,"spark-chat-state").apply{isDaemon=true}
    }
    override fun execute(command:Runnable)=worker.execute(command)
}

/** Match immutable history content. Read-back codecs normalize optional
 * presentation metadata, which must not invalidate an ordinary draft write.
 * Generated-image and weather receipts/pending authority are durable content identity. */
internal fun sameChatLineage(a:List<ChatMessage>, b:List<ChatMessage>):Boolean =
    a===b || a.size==b.size&&a.indices.all{i->
        val x=a[i];val y=b[i]
        x.id==y.id&&x.role==y.role&&x.text==y.text&&
            x.attachments==y.attachments&&x.timerReceipt==y.timerReceipt&&x.generatedImage==y.generatedImage&&
            x.weatherCard==y.weatherCard&&x.awaitingWeatherCity==y.awaitingWeatherCity&&x.weatherSchedulePending==y.weatherSchedulePending&&
            x.explicitImageRequest==y.explicitImageRequest&&x.imageReceiptUnavailable==y.imageReceiptUnavailable
    }
