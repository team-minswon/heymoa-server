package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.contextclassification.application.dto.AmendDelta
import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.CorrectDelta
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.ReaffirmDelta
import com.heymoa.contextclassification.application.dto.ResolveDelta
import com.heymoa.contextclassification.application.dto.RetractDelta
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit

@Component
class ApplyContextClassificationRunHandler(
    private val noteRepository: NoteRepository,
    private val runRepository: ContextClassificationRunRepository,
    private val queryDao: ContextClassificationQueryDao,
    private val rangeValidator: ContextSnapshotRangeValidator,
    private val snapshotKeyCalculator: ContextSnapshotKeyCalculator,
    private val applyValidator: ContextApplyValidator,
    private val store: ContextClassificationStore,
    private val metrics: ContextClassificationMetrics,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: ApplyContextClassificationCommand): ContextClassificationRunResult {
        val startedNanos = System.nanoTime()
        // Note 행 락을 apply 본문과 분리해 잰다. 회의 종료(EndMeetingService)가 같은 행을 잡으므로
        // 여기서 밀리는 것과 질의가 느린 것은 원인도 대책도 다르다.
        noteRepository.findByIdForUpdate(command.noteId) ?: throw NoteNotFoundException()
        val lockNanos = System.nanoTime() - startedNanos
        metrics.noteLockAcquired(lockNanos)
        val run = checkNotNull(runRepository.findByRunKeyForUpdate(command.runKey))
        if (run.noteId != command.noteId) throw ContextRunKeyNoteMismatchException()
        if (run.payloadHash != command.payloadHash) throw ContextRunKeyPayloadMismatchException()
        if (run.status != ContextClassificationRunStatus.IN_PROGRESS) {
            return result(
                run.runKey,
                run.noteId,
                run.payloadHash,
                run.status,
                run.appliedCount,
                run.appliedSemanticUnitCount,
                run.appliedAt,
                run.dropCount,
                run.candidateIdsJson,
            )
        }

        val contextFromSequence = if (command.contextFromSequenceOmitted) {
            metrics.legacyContextRangeOmitted()
            if (command.fromSequence == 1L) null else maxOf(1, command.fromSequence - LEGACY_CONTEXT_SEGMENTS)
        } else {
            command.contextFromSequence
        }
        val snapshot = queryDao.readSnapshot(
            command.noteId,
            command.fromSequence - 1,
            command.toSequence,
            contextFromSequence,
        ) ?: throw NoteNotFoundException()
        try {
            rangeValidator(
                command.fromSequence - 1,
                command.toSequence,
                contextFromSequence,
                snapshot.contextWindow,
                snapshot.batch,
            )
        } catch (_: ContextSnapshotRangeInvalidException) {
            throw ContextApplyInvalidException(ContextApplyRejectReason.SNAPSHOT_RANGE_INVALID)
        }
        if (snapshotKeyCalculator(snapshot) != command.snapshotKey) throw ContextSnapshotStaleException()

        applyValidator(command, snapshot)

        val lines = command.renderedLineMap.associateBy { it.line }
        if (lines.size != command.renderedLineMap.size) {
            throw ContextApplyInvalidException(ContextApplyRejectReason.LINE_NUMBER_DUPLICATED)
        }
        val candidateIds = mutableListOf<String>()
        var appliedCount = 0
        val appliedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        command.deltas.sortedBy { it.outputOrdinal }.forEach { delta ->
            when (delta) {
                is CreateDelta -> candidateIds += store.createCandidate(
                    command.noteId,
                    run.id,
                    delta.outputOrdinal,
                    "CREATE",
                    delta.resultKind,
                    delta.content,
                    delta.evidence,
                    delta.contextAnchors,
                    lines,
                )

                is AmendDelta -> {
                    store.reviseCandidate(
                        run.id,
                        delta.outputOrdinal,
                        "AMEND",
                        delta.targetCandidateId,
                        delta.expectedTargetRevision,
                        delta.content,
                        null,
                        null,
                        delta.evidence,
                        delta.contextAnchors,
                        lines,
                    )
                    candidateIds += delta.targetCandidateId
                }

                is CorrectDelta -> {
                    store.reviseCandidate(
                        run.id,
                        delta.outputOrdinal,
                        "CORRECT",
                        delta.targetCandidateId,
                        delta.expectedTargetRevision,
                        delta.content,
                        null,
                        null,
                        delta.evidence,
                        delta.contextAnchors,
                        lines,
                    )
                    candidateIds += delta.targetCandidateId
                }

                is RetractDelta -> {
                    store.reviseCandidate(
                        run.id,
                        delta.outputOrdinal,
                        "RETRACT",
                        delta.targetCandidateId,
                        delta.expectedTargetRevision,
                        null,
                        "CLOSED",
                        "RETRACTED",
                        delta.evidence,
                        delta.contextAnchors,
                        lines,
                    )
                    candidateIds += delta.targetCandidateId
                }

                is ResolveDelta -> {
                    store.reviseCandidate(
                        run.id,
                        delta.outputOrdinal,
                        "RESOLVE",
                        delta.targetCandidateId,
                        delta.expectedTargetRevision,
                        null,
                        "CLOSED",
                        "RESOLVED",
                        emptyList(),
                        emptyList(),
                        lines,
                    )
                    val results = delta.results.sortedBy { it.resultOrdinal }.map { resolved ->
                        resolved.resultOrdinal to store.createCandidate(
                            command.noteId,
                            run.id,
                            delta.outputOrdinal,
                            "RESOLVE",
                            resolved.resultKind,
                            resolved.content,
                            resolved.evidence,
                            resolved.contextAnchors,
                            lines,
                        )
                    }
                    store.createResolution(
                        run.id,
                        delta.outputOrdinal,
                        delta.targetCandidateId,
                        delta.expectedTargetRevision + 1,
                        results,
                    )
                    candidateIds += delta.targetCandidateId
                    candidateIds += results.map { it.second }
                }

                is ReaffirmDelta -> {
                    store.reaffirmCandidate(
                        run.id,
                        delta.outputOrdinal,
                        delta.targetCandidateId,
                        delta.expectedTargetRevision,
                        delta.evidence,
                        delta.contextAnchors,
                        lines,
                    )
                    candidateIds += delta.targetCandidateId
                }
            }
            if (delta !is ReaffirmDelta) {
                store.saveOperationOutbox(run.id, delta.outputOrdinal, appliedAt)
            }
            appliedCount++
        }
        command.drops.forEach { store.saveDrop(run.id, it.outputOrdinal, it.reason) }
        val status = when {
            appliedCount == 0 && command.drops.isNotEmpty() -> ContextClassificationRunStatus.REJECTED_OUTPUT
            appliedCount > 0 && command.drops.isNotEmpty() -> ContextClassificationRunStatus.PARTIAL_RECORDED
            else -> ContextClassificationRunStatus.APPLIED
        }
        if (status == ContextClassificationRunStatus.APPLIED ||
            status == ContextClassificationRunStatus.PARTIAL_RECORDED
        ) {
            store.saveSuccessfulRunRange(
                run.id,
                command.fromSequence,
                command.toSequence,
                command.rawDeltaSaturated,
                command.semanticUnitSaturated,
            )
            val firstBatchSegment = snapshot.batch.first()
            val lastBatchSegment = snapshot.batch.last()
            store.saveBatchOutbox(
                run.id,
                status,
                command.fromSequence,
                command.toSequence,
                firstBatchSegment.startedAtMs,
                lastBatchSegment.endedAtMs,
                command.rawDeltaSaturated,
                command.semanticUnitSaturated,
                appliedAt,
            )
        }
        val result = ContextClassificationRunResult(
            command.runKey,
            command.noteId,
            command.payloadHash,
            null,
            status,
            appliedCount,
            command.semanticUnitCount,
            appliedAt,
            command.drops.size,
            candidateIds,
        )
        metrics.applied(System.nanoTime() - startedNanos)
        log.info(
            "문맥 분류 적용 완료: noteId={}, runKey={}, status={}, appliedCount={}, dropCount={}, " +
                "noteLockMs={}, totalMs={}",
            command.noteId,
            command.runKey,
            status,
            appliedCount,
            command.drops.size,
            lockNanos / 1_000_000,
            (System.nanoTime() - startedNanos) / 1_000_000,
        )
        run.complete(
            status,
            command.snapshotKey,
            appliedCount,
            command.semanticUnitCount,
            appliedAt,
            command.drops.size,
            objectMapper.writeValueAsString(candidateIds),
            objectMapper.writeValueAsString(result),
        )
        return result
    }

    private fun result(
        runKey: String,
        noteId: String,
        payloadHash: String,
        status: ContextClassificationRunStatus,
        appliedCount: Int?,
        appliedSemanticUnitCount: Int?,
        appliedAt: java.time.Instant?,
        dropCount: Int?,
        candidateIdsJson: String?,
    ) = ContextClassificationRunResult(
        runKey,
        noteId,
        payloadHash,
        null,
        status,
        appliedCount ?: 0,
        appliedSemanticUnitCount ?: 0,
        appliedAt,
        dropCount ?: 0,
        candidateIdsJson?.let { objectMapper.readValue(it, Array<String>::class.java).toList() }.orEmpty(),
    )

    private companion object {
        const val LEGACY_CONTEXT_SEGMENTS = 40L
    }
}
