package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
import org.slf4j.LoggerFactory
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * 이 태스크가 내려간다는 것을 알면 전사 부착을 다른 태스크로 옮긴다.
 *
 * **먼저 ECS 제어면에 묻는다.** 배포에서 ALB 가 해제 지연(60초) 끝에 소켓을 끊고 SIGTERM 은 그 뒤에 와서,
 * SIGTERM 에 기대면 브라우저가 소켓이 끊긴 뒤에야 안다. 제어면은 해제를 시작할 때 이미 알아 5초 주기로도 55초가 남는다.
 * ECS 밖이거나 그걸 놓쳤으면 **컨텍스트 종료가 받는다** — 웹소켓 브로커가 멈추기 전에 발행되는 이벤트다.
 */
@Component
class TranscriptionDrainScheduler(
    private val metadata: EcsTaskMetadataClient,
    private val streamHandler: TranscriptionStreamHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 5초 주기라 실패가 이어지면 하루 17,280줄이다. 유형이 바뀔 때만 적는다 — 권한이 빠지면 첫 줄로 안다. */
    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "PT5S")
    fun run() {
        val stopping = runCatching { metadata.isStopping() }
            .onSuccess { lastFailure = null }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("태스크가 내려가는지 ECS 에 묻지 못했습니다: errorType={}", type, it)
                lastFailure = type
            }
            .getOrDefault(false)
        // 옮긴 뒤 밀린 행·발화를 DB 에 쓰는 데는 마감이 없다. 공용 스케줄러 스레드를 거기 묶지 않는다. 두 번째부터는 곧바로 끝난다
        if (stopping) {
            Thread.ofVirtual().name("transcription-drain").start {
                streamHandler.drainAll(CONTROL_PLANE_NOTICE)
            }
        }
    }

    @EventListener(ContextClosedEvent::class)
    fun onShutdown() {
        streamHandler.drainAll(STOP_NOTICE)
    }

    private companion object {
        /** 제어면이 알린 뒤 ALB 가 소켓을 끊기까지(해제 지연 60초 − 묻는 주기 5초). */
        val CONTROL_PLANE_NOTICE: Duration = Duration.ofSeconds(55)

        /**
         * SIGTERM 에서 SIGKILL 까지(ECS stopTimeout·compose stop_grace_period 30초)에서 옮긴 뒤 행·발화를 쓸 몫(5초)을 뺐다. 드레인 뒤
         * graceful shutdown(열린 SSE 가 있으면 20초)까지 합치면 30초를 넘어 SIGKILL 이 남은 SSE·요청을 끊는다. graceful 도 SSE 는
         * 끊으므로, 겹침을 5초로 줄이는 쪽보다 낫다고 봤다(APP-728). ECS 에서는 제어면 신호가 먼저 온다.
         */
        val STOP_NOTICE: Duration = Duration.ofSeconds(25)
    }
}
