package com.heymoa.contextclassification.infra

import com.heymoa.contextclassification.application.RelayContextOutboxService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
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
