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
        var published = 0
        var failed = 0
        val rows = repository.lockPending(limit)
        rows.forEach { row ->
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
                published++
            } catch (_: OutboxDecodeException) {
                fail(row, ContextOutboxFailureCode.PAYLOAD_DECODE_FAILED)
                failed++
            } catch (_: OutboxProjectionException) {
                fail(row, ContextOutboxFailureCode.TRANSCRIPT_PROJECTION_FAILED)
                failed++
            }
        }
        // 빈 tick 은 안 남긴다 — 5초마다 도니 부피만 는다. 대신 한 번이라도 옮겼으면 남겨서
        // 중계가 살아 있는지와 얼마나 밀렸는지를 본다. `published + failed == limit` 이 계속
        // 이어지면 유입이 처리량을 넘은 것이다 — 전역 advisory lock 하나로 직렬화되므로
        // 인스턴스를 늘려도 안 빨라진다.
        if (rows.isNotEmpty()) {
            log.info(
                "context outbox 중계 완료: published={}, failed={}, batchSize={}",
                published,
                failed,
                limit,
            )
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
