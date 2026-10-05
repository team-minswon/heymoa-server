package com.heymoa.note.presentation.ws

import com.heymoa.transcription.presentation.ws.TranscriptionSocketRegistry
import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.stereotype.Component

/**
 * 노트 토픽 발신 쪽의 포화 게이지 셋 (APP-876). executor 지표 전체를 켜지 않고 필요한 값만 낸다 —
 * 스레드풀 7종 × 풀 개수는 계열 한도를 먹는다(APP-654, `management.metrics.enable.executor`).
 */
@Component
class NoteTopicGauges(
    @param:Qualifier("noteTopicOutboundExecutor") private val outbound: ThreadPoolTaskExecutor,
    private val sockets: TranscriptionSocketRegistry,
    private val interceptor: NoteTopicSubscriptionInterceptor,
) {
    @PostConstruct
    fun register() {
        NoteTopicMetrics.gauge("note.topic.outbound.queue.size") { outbound.threadPoolExecutor.queue.size }
        // 소켓 하나를 전사와 노트 토픽이 같이 쓰므로 이름에 note 를 안 붙인다
        NoteTopicMetrics.gauge("stomp.socket.active") { sockets.openCount }
        NoteTopicMetrics.gauge("note.topic.subscription.active") { interceptor.activeSubscriptions }
    }
}
