package com.heymoa.contextclassification.infra

import com.heymoa.contextclassification.application.PublishTranscriptAnalysisRunService
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(
    prefix = "context-classification.outbox-relay",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class ContextOutboxRelayScheduler(
    private val relayService: PublishTranscriptAnalysisRunService,
    private val properties: ContextOutboxRelayProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${context-classification.outbox-relay.interval}")
    fun relay() {
        try {
            relayService(properties.batchSize)
        } catch (exception: RuntimeException) {
            log.error("context outbox 중계 실패, 다음 tick 에 다시 시도한다: batchSize={}", properties.batchSize, exception)
        }
    }
}
