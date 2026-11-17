package com.heymoa.note.presentation.ws

import com.heymoa.transcription.presentation.ws.TranscriptionSocketRegistry
import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.stereotype.Component

@Component
class NoteTopicGauges(
    @param:Qualifier("noteTopicOutboundExecutor") private val outbound: ThreadPoolTaskExecutor,
    private val sockets: TranscriptionSocketRegistry,
    private val interceptor: NoteTopicSubscriptionInterceptor,
) {
    @PostConstruct
    fun register() {
        NoteTopicMetrics.gauge("note.topic.outbound.queue.size") { outbound.threadPoolExecutor.queue.size }
        NoteTopicMetrics.gauge("stomp.socket.active") { sockets.openCount }
        NoteTopicMetrics.gauge("note.topic.subscription.active") { interceptor.activeSubscriptions }
    }
}
