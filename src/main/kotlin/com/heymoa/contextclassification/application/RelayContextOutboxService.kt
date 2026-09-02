package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ProposalChangedEvent
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunAppliedEvent
import com.heymoa.contextclassification.domain.ContextOutboxEvent
import com.heymoa.contextclassification.infra.persistence.PostgresAdvisoryRelayLease
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class RelayContextOutboxService(
    private val lease: PostgresAdvisoryRelayLease,
    private val outboxRepository: ContextOutboxEventRepository,
    private val runRepository: TranscriptAnalysisRunRepository,
    private val runQueryDao: TranscriptAnalysisRunQueryDao,
    private val viewerQueryDao: ProposalViewerQueryDao,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(limit: Int) {
        require(limit > 0)
        lease.tryHold {
            val events = outboxRepository.claimPending(limit)
            events.forEach { event ->
                project(event).forEach(eventPublisher::publishEvent)
                event.publish(clock.instant())
            }
            if (events.isNotEmpty()) {
                log.info("context outbox 중계 완료: published={}, batchSize={}", events.size, limit)
            }
        }
    }

    private fun project(event: ContextOutboxEvent): List<Any> {
        val eventId = checkNotNull(event.id)
        val run = checkNotNull(runRepository.findById(event.runId))
        val occurredAt = checkNotNull(run.completedAt)
        val changeId = event.changeId
            ?: return listOfNotNull(
                runQueryDao.findAppliedRanges(event.noteId).firstOrNull { it.runId == event.runId }
                    ?.let { TranscriptAnalysisRunAppliedEvent(eventId, event.noteId, occurredAt, it) },
            )
        return viewerQueryDao.findRevisionsOfChange(changeId).mapIndexed { ordinal, revision ->
            ProposalChangedEvent(eventId, event.noteId, ordinal, occurredAt, revision)
        }
    }
}
