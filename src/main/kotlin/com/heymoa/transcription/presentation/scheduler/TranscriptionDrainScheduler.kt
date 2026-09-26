package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
import org.slf4j.LoggerFactory
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 이 태스크가 내려간다는 것을 알면 전사 부착을 다른 태스크로 옮긴다.
 *
 * **먼저 ECS 에 묻는다.** 배포에서 ALB 드레인(60초)이 SIGTERM(89~107초)보다 먼저 소켓을 끊어서, SIGTERM 에
 * 기대면 브라우저가 소켓이 끊긴 뒤에야 안다. 2초마다 태스크 메타데이터의 `DesiredStatus` 를 본다.
 * ECS 밖이거나 그걸 놓쳤으면 **컨텍스트 종료가 받는다** — 웹소켓 브로커가 멈추기 전에 발행되는 이벤트다.
 */
@Component
class TranscriptionDrainScheduler(
    private val metadata: EcsTaskMetadataClient,
    private val streamHandler: TranscriptionStreamHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "PT2S")
    fun run() {
        val stopping = runCatching { metadata.isStopping() }
            .onFailure { log.debug("태스크 메타데이터 조회 실패", it) }
            .getOrDefault(false)
        if (stopping) streamHandler.drainAll()
    }

    @EventListener(ContextClosedEvent::class)
    fun onShutdown() {
        streamHandler.drainAll()
    }
}
