package com.heymoa.contextclassification.infra

import com.heymoa.contextclassification.application.RelayContextOutboxService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class ContextOutboxRelayScheduler(private val relayService: RelayContextOutboxService) {
    @Scheduled(fixedDelayString = "\${context-classification.outbox-relay.interval:PT5S}")
    fun relay() = relayService(DEFAULT_BATCH_SIZE)

    companion object {
        private const val DEFAULT_BATCH_SIZE = 100
    }
}
