package com.heymoa.outbox.presentation.scheduler

import com.heymoa.outbox.application.PublishOutboxHandler
import com.heymoa.outbox.infra.OutboxSchedulerConfig.Companion.OUTBOX_SCHEDULER
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class OutboxPublishScheduler(
    private val publishOutboxHandler: PublishOutboxHandler,
    @Value("\${outbox.publish.batch:100}") private val batch: Int,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(
        fixedDelayString = "\${outbox.publish.interval:PT10S}",
        scheduler = OUTBOX_SCHEDULER,
    )
    fun publish() {
        try {
            drain()
        } finally {
            publishOutboxHandler.observeOldestPending()
        }
    }

    private fun drain() {
        repeat(batch) {
            if (!publishOutboxHandler.publishNext()) return
        }
        log.info("아웃박스 발행 배치 처리 완료: count={}", batch)
    }
}
