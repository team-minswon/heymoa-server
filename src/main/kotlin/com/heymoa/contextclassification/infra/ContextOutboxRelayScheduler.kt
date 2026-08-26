package com.heymoa.contextclassification.infra

import com.heymoa.contextclassification.application.RelayContextOutboxService
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * outbox 를 읽어 후보 변경 이벤트를 발행한다.
 *
 * 소비자(`NoteTopicEventListener`)가 같은 릴리스에 있으므로 **기본값이 켜짐이다.** 끄면 REST 정본은
 * 그대로 남고 event 만 멈추며, 미발행 outbox 는 DB 에 쌓여 있다가 다시 켜는 순간 흘러간다.
 *
 * **끄는 것은 재시작이 필요하다.** 조건은 bean 생성 시점에만 평가되므로 환경 변수만 바꾸고 두면
 * 이미 뜬 scheduler 는 계속 돈다. 코드를 되돌리는 대신 설정 한 줄로 멈출 수 있다는 뜻이지, 무중단으로
 * 멈춘다는 뜻이 아니다.
 */
@Component
@ConditionalOnProperty(
    prefix = "context-classification.outbox-relay",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class ContextOutboxRelayScheduler(private val relayService: RelayContextOutboxService) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${context-classification.outbox-relay.interval:PT5S}")
    fun relay() {
        try {
            relayService(DEFAULT_BATCH_SIZE)
        } catch (exception: RuntimeException) {
            // 여기서 안 잡으면 Spring 이 문맥 없는 ERROR 한 줄만 남기고 다음 tick 으로 넘어간다.
            // 5초 주기라 계속 실패하면 같은 줄이 쌓이므로 batchSize 를 붙여 어느 경로인지 알 수 있게 한다.
            log.error("context outbox 중계 실패, 다음 tick 에 다시 시도한다: batchSize={}", DEFAULT_BATCH_SIZE, exception)
        }
    }

    companion object {
        private const val DEFAULT_BATCH_SIZE = 100
    }
}
