package com.heymoa.contextclassification.infra

import com.heymoa.contextclassification.application.RelayContextOutboxService
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * outbox 를 읽어 후보 변경 이벤트를 발행한다.
 *
 * **기본값이 꺼짐이다.** `publishEvent` 는 리스너가 0개여도 정상 반환하므로, 소비자가 없는 상태로
 * 이것이 돌면 `published_at` 만 찍히고 이벤트는 아무도 못 받은 채 완료 처리된다. 나중에 소비자를
 * 배포해도 그 사이의 이벤트는 영영 오지 않는다. 소비자(APP-459 의 노트 토픽 리스너)가 같이
 * 배포되는 시점에 이 값을 켠다. 그때까지 미발행 outbox 는 DB 에 남아 있다가 흘러간다.
 */
@Component
@ConditionalOnProperty(
    prefix = "context-classification.outbox-relay",
    name = ["enabled"],
    havingValue = "true",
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
