package com.heymoa.proposal.presentation.scheduler

import com.heymoa.proposal.application.PublishTranscriptAnalysisRunService
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunCompletedEvent
import com.heymoa.proposal.infra.TranscriptAnalysisPublishProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/** kick 은 요청 스레드가 아니라 `taskScheduler` 풀에 얹습니다. AFTER_COMMIT 콜백 안의 REQUIRED 트랜잭션은 끝난 트랜잭션에 합류해 커밋되지 않습니다. */
@Component
class TranscriptAnalysisPublishScheduler(
    private val publishService: PublishTranscriptAnalysisRunService,
    private val properties: TranscriptAnalysisPublishProperties,
    @param:Qualifier("taskScheduler") private val taskScheduler: ThreadPoolTaskScheduler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val kickPending = AtomicBoolean(false)

    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "\${transcript-analysis.publish.interval}")
    fun tick() = publish()

    @TransactionalEventListener
    fun onRunCompleted(event: TranscriptAnalysisRunCompletedEvent) {
        if (!properties.kick) return
        if (!kickPending.compareAndSet(false, true)) return
        try {
            taskScheduler.execute {
                kickPending.set(false)
                publish()
            }
        } catch (exception: RejectedExecutionException) {
            kickPending.set(false)
            log.warn("전사 분석 발행 kick 거절: noteId={}, runId={}", event.noteId, event.runId)
        }
    }

    private fun publish() {
        try {
            publishService(properties.batchSize)
            lastFailure = null
        } catch (exception: RuntimeException) {
            val type = exception.javaClass.simpleName
            if (type != lastFailure) {
                log.warn(
                    "전사 분석 run 발행 실패: batchSize={}, exception={}",
                    properties.batchSize,
                    type,
                )
            }
            lastFailure = type
        }
    }
}
