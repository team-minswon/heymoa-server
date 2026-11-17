package com.heymoa.proposal.application

import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.shared.application.event.NoteTopicEvent
import com.heymoa.shared.application.event.ProposalChangedEvent
import com.heymoa.shared.application.event.TranscriptAnalysisRunAppliedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class PublishTranscriptAnalysisRunService(
    private val lease: RelayLeasePort,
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
                runRepository.save(run)
            }
            if (runs.isNotEmpty()) {
                log.info("전사 분석 run 발행 완료: count={}, batchSize={}", runs.size, limit)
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
