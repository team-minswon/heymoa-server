package com.heymoa.outbox.infra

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

    /**
     * 커밋 직후 깨우는 경로를 두지 않는다. 그 경로는 executor 하나이거나 요청 스레드에서
     * 외부 왕복을 기다리는 것 둘 중 하나인데, 주기를 짧게 잡으면 둘 다 없이 끝난다.
     * 대기 상한이 곧 이 주기다.
     */
    @Scheduled(
        // **`initialDelay` 가 없으면 컨텍스트가 뜨자마자 한 번 돈다.** 검사는 주기를 길게 눌러
        // 이 tick 을 안 돌게 두는데 그 한 번은 그래도 돌아, 표를 비우는 TRUNCATE 와 부딪힌다.
        initialDelayString = "\${outbox.publish.interval:PT10S}",
        fixedDelayString = "\${outbox.publish.interval:PT10S}",
        scheduler = OUTBOX_SCHEDULER,
    )
    fun publish() {
        repeat(batch) {
            if (!publishOutboxHandler.publishNext()) return
        }
        log.info("아웃박스 발행 배치가 찼다: batch={}", batch)
    }
}
