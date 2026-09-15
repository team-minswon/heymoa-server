package com.heymoa.proposal.presentation.scheduler

import com.heymoa.proposal.application.PublishTranscriptAnalysisRunService
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunCompletedEvent
import com.heymoa.proposal.infra.TranscriptAnalysisPublishProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 발행 스위퍼를 두 자리에서 부른다 — apply 커밋 직후(kick)와 주기 tick.
 *
 * kick 은 요청 스레드에서 스위퍼를 직접 돌리지 않고 `taskScheduler` 풀에 얹는다. AFTER_COMMIT
 * 콜백 안에서는 REQUIRED 트랜잭션이 이미 끝난 트랜잭션에 합류해 커밋되지 않고, 브로커가 멎었을
 * 때 apply 응답이 그 타임아웃만큼 막힌다. tick 은 kick 이 놓친 것(커밋 뒤 죽음, lock 경합)을 줍는다.
 *
 * 한 빈에 둘을 두어 `enabled` 하나가 같이 가른다. 끄면 run 행이 미표시로 쌓였다가 켜면 흘러간다.
 */
@Component
@ConditionalOnProperty(
    prefix = "transcript-analysis.publish",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class TranscriptAnalysisPublishScheduler(
    private val publishService: PublishTranscriptAnalysisRunService,
    private val properties: TranscriptAnalysisPublishProperties,
    @param:Qualifier("taskScheduler") private val taskScheduler: ThreadPoolTaskScheduler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 얹혀서 아직 시작하지 않은 kick 이 있으면 또 얹지 않는다. 그 kick 이 이 run 도 집는다. */
    private val kickPending = AtomicBoolean(false)

    @Scheduled(fixedDelayString = "\${transcript-analysis.publish.interval}")
    fun tick() = publish()

    @TransactionalEventListener
    fun onRunCompleted(event: TranscriptAnalysisRunCompletedEvent) {
        if (!kickPending.compareAndSet(false, true)) return
        try {
            taskScheduler.execute {
                kickPending.set(false)
                publish()
            }
        } catch (exception: RejectedExecutionException) {
            // 셧다운 중이다. 플래그를 내려 둬야 다음 기동이 아니라 다음 apply 가 다시 얹을 수 있다.
            kickPending.set(false)
            log.warn("발행 kick 을 얹지 못했다, 다음 tick 이 줍는다: noteId={}, runId={}", event.noteId, event.runId)
        }
    }

    private fun publish() {
        try {
            publishService(properties.batchSize)
        } catch (exception: RuntimeException) {
            log.error("전사 분석 run 발행 실패, 다음 tick 에 다시 시도한다: batchSize={}", properties.batchSize, exception)
        }
    }
}
