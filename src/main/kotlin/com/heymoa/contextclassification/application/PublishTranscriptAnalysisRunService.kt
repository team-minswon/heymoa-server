package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ProposalChangedEvent
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunAppliedEvent
import com.heymoa.contextclassification.domain.TranscriptAnalysisRun
import com.heymoa.contextclassification.infra.persistence.PostgresAdvisoryRelayLease
import com.heymoa.note.application.event.NoteTopicEvent
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 발행 대기 run 을 원장에서 투영해 노트 토픽 이벤트로 내고 `published_at` 을 찍는다.
 *
 * run 하나가 발행 단위다. 변경 id 순으로 판을 내고 run 구간을 마지막에 낸다. 이벤트는 이
 * 트랜잭션의 AFTER_COMMIT 에서 브로커로 나가므로, 투영이나 표시가 실패하면 되돌려져 다음
 * 기회에 같은 run 을 다시 집는다. 낼 것이 없는 run(거절·판 없음)도 표시해 대기열에서 뺀다.
 */
@Service
class PublishTranscriptAnalysisRunService(
    private val lease: PostgresAdvisoryRelayLease,
    private val runRepository: TranscriptAnalysisRunRepository,
    private val runQueryDao: TranscriptAnalysisRunQueryDao,
    private val proposalQueryDao: ProposalQueryDao,
    private val viewerQueryDao: ProposalViewerQueryDao,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(limit: Int) {
        require(limit > 0)
        lease.tryHold {
            val runs = runRepository.claimUnpublished(limit)
            runs.forEach { run ->
                project(run).forEach(eventPublisher::publishEvent)
                run.publish(clock.instant())
            }
            if (runs.isNotEmpty()) {
                log.info("전사 분석 run 발행 완료: published={}, batchSize={}", runs.size, limit)
            }
        }
    }

    private fun project(run: TranscriptAnalysisRun): List<NoteTopicEvent> {
        val occurredAt = checkNotNull(run.completedAt)
        val changed = proposalQueryDao.findChangeIdsByRunId(run.id).flatMap { changeId ->
            viewerQueryDao.findRevisionsOfChange(changeId).map { ProposalChangedEvent(run.noteId, occurredAt, it) }
        }
        val applied = runQueryDao.findAppliedRanges(run.noteId).firstOrNull { it.runId == run.id }
            ?.let { TranscriptAnalysisRunAppliedEvent(run.noteId, occurredAt, it) }
        return changed + listOfNotNull(applied)
    }
}
