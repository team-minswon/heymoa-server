package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateDelivery
import com.heymoa.contextclassification.application.dto.ContextCandidateEvidenceProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionProjection
import com.heymoa.contextclassification.application.dto.ContextClassificationBatchDelivery
import com.heymoa.contextclassification.application.dto.NoteContextCandidateChangedEvent
import com.heymoa.contextclassification.application.dto.NoteContextClassificationBatchAppliedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

class OutboxProjectionException : RuntimeException("transcript projection이 일치하지 않습니다")

@Service
class RelayContextOutboxService(
    private val repository: ContextOutboxDeliveryRepository,
    private val codec: ContextOutboxMessageCodec,
    private val viewerQueryDao: ContextCandidateViewerQueryDao,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(limit: Int) {
        require(limit > 0)
        repository.lockPending(limit).forEach { row ->
            try {
                val events = when (val delivery = codec.decode(row)) {
                    is ContextCandidateDelivery -> candidateEvents(delivery)

                    is ContextClassificationBatchDelivery -> listOf(
                        NoteContextClassificationBatchAppliedEvent(
                            delivery.eventId,
                            delivery.noteId,
                            delivery.occurredAt,
                            delivery.range,
                        ),
                    )
                }
                events.forEach(eventPublisher::publishEvent)
                repository.markPublished(row, clock.instant())
            } catch (_: OutboxDecodeException) {
                fail(row, ContextOutboxFailureCode.PAYLOAD_DECODE_FAILED)
            } catch (_: OutboxProjectionException) {
                fail(row, ContextOutboxFailureCode.TRANSCRIPT_PROJECTION_FAILED)
            }
        }
    }

    private fun candidateEvents(delivery: ContextCandidateDelivery): List<NoteContextCandidateChangedEvent> {
        val requestedSegmentIds = delivery.changes.flatMap { change ->
            change.evidenceLinks.map { it.segmentId }
        }.distinct()
        val metadata = viewerQueryDao.findTranscriptDisplayMetadata(delivery.noteId, requestedSegmentIds)
        if (metadata.size != requestedSegmentIds.size || metadata.map { it.segmentId }.toSet().size != metadata.size) {
            throw OutboxProjectionException()
        }
        val metadataById = metadata.associateBy { it.segmentId }
        return delivery.changes.map { change ->
            val evidence = change.evidenceLinks.map { link ->
                val display = metadataById[link.segmentId] ?: throw OutboxProjectionException()
                if (display.sequence != link.sequence) throw OutboxProjectionException()
                ContextCandidateEvidenceProjection(
                    link.segmentId,
                    link.sequence,
                    link.role,
                    display.text,
                    display.startedAtMs,
                    display.endedAtMs,
                )
            }
            NoteContextCandidateChangedEvent(
                delivery.eventId,
                delivery.noteId,
                change.changeOrdinal,
                delivery.occurredAt,
                ContextCandidateRevisionProjection(
                    change.candidateId,
                    change.revision,
                    change.kind,
                    change.status,
                    change.closeReason,
                    change.content,
                    change.operation,
                    change.revisionSource,
                    evidence,
                    change.createdSequence,
                    change.lastEvidenceSequence,
                    change.aiSemanticRevisionCount,
                    change.resolvesCandidateId,
                ),
            )
        }
    }

    private fun fail(row: ContextOutboxRow, code: ContextOutboxFailureCode) {
        repository.markFailed(row, clock.instant(), code)
        log.warn(
            "context outbox 격리: eventId={}, noteId={}, source={}, failureCode={}",
            row.id,
            row.noteId,
            row.source,
            code,
        )
    }
}
