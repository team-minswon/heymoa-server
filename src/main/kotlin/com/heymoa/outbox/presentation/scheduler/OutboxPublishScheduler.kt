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

    /**
     * 정본 발행 경로다. 커밋 직후 시도([com.heymoa.outbox.application.OutboxCommitKick])가 놓친
     * 행(풀 가득, 프로세스 종료)을 이 주기가 줍는다.
     *
     * `initialDelay` 가 없어 **기동 직후 한 번 바로 돈다.** 재시작으로 밀린 것을 기다리지 않고
     * 비운다. 예전에는 이 tick 이 검사와 부딪혀 미뤄 뒀는데, 이제 검사에는 시계가 없다
     * ([com.heymoa.common.infra.scheduling.SchedulingConfig]).
     */
    @Scheduled(
        fixedDelayString = "\${outbox.publish.interval:PT10S}",
        scheduler = OUTBOX_SCHEDULER,
    )
    fun publish() {
        try {
            drain()
        } finally {
            // 발행이 실패해도 정체는 재야 한다 -- 그때가 이 지표가 필요한 때다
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
