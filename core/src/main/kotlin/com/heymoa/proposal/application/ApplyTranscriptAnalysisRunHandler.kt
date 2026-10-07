package com.heymoa.proposal.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunCompletedEvent
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunResult
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNoteMismatchException
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalChange
import com.heymoa.proposal.domain.ProposalCitation
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.proposal.domain.operation.LedgerPlanContext
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.shared.infra.TranscriptAnalysisApplyProperties
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class ApplyTranscriptAnalysisRunHandler(
    private val noteRepository: NoteRepository,
    private val runRepository: TranscriptAnalysisRunRepository,
    private val runQueryDao: TranscriptAnalysisRunQueryDao,
    private val proposalRepository: ProposalRepository,
    private val proposalQueryDao: ProposalQueryDao,
    private val citedSegmentQueryDao: CitedSegmentQueryDao,
    private val properties: TranscriptAnalysisApplyProperties,
    private val metrics: TranscriptAnalysisMetrics,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val validation = TranscriptAnalysisApplyValidation(properties.metadataMaxSize.toBytes())

    @Transactional
    operator fun invoke(command: ApplyTranscriptAnalysisRunCommand): TranscriptAnalysisRunResult {
        val startedNanos = System.nanoTime()
        noteRepository.findByIdForUpdate(command.noteId) ?: throw NoteNotFoundException()
        val lockNanos = System.nanoTime() - startedNanos
        metrics.noteLockAcquired(lockNanos)
        val run = checkNotNull(runRepository.findByIdForUpdate(command.runId))
        if (run.noteId != command.noteId) throw TranscriptAnalysisRunNoteMismatchException()
        if (run.completed) {
            run.rejectionReason?.let { throw TranscriptAnalysisApplyInvalidException(it) }
            return runQueryDao.findResult(run)
        }

        val batchSize = command.toSequence - command.fromSequence + 1
        if (citedSegmentQueryDao.countInRange(command.noteId, command.fromSequence, command.toSequence) != batchSize) {
            invalid(TranscriptAnalysisRejectReason.SEQUENCE_RANGE_INVALID)
        }
        val heads = proposalQueryDao.findHeads(command.noteId).associateBy { it.key.proposalId }
        val sequences = citedSegmentQueryDao.findSequences(command.noteId, citedSegmentIds(command))
        validation.validate(command, heads, sequences)

        command.deltas.forEach { delta ->
            val head = delta.target?.let { heads.getValue(it.proposalId) }
            val change = proposalRepository.saveChange(
                delta.target?.let {
                    ProposalChange.of(command.noteId, run.id, delta.operation.name, it, delta.metadata)
                }
                    ?: ProposalChange.create(command.noteId, run.id, delta.metadata),
            )
            val plan = delta.operation.plan(
                delta,
                LedgerPlanContext(
                    checkNotNull(change.id),
                    head,
                    ::newProposalId,
                    sequences::getValue,
                    command.fromSequence,
                ),
            )
            plan.proposals.forEach { proposalRepository.saveProposal(it) }
            plan.citations.forEach { planned ->
                proposalRepository.saveCitationIfAbsent(
                    ProposalCitation.of(
                        planned.proposal,
                        planned.citation.segmentId,
                        planned.citation.role,
                        checkNotNull(change.id),
                        planned.citation.metadata,
                    ),
                )
            }
        }
        run.complete(clock.instant(), runRepository.nextCompletionOrder(command.noteId))
        val completed = runRepository.save(run)
        eventPublisher.publishEvent(TranscriptAnalysisRunCompletedEvent(command.noteId, completed.id))
        val result = runQueryDao.findResult(completed)
        metrics.applied(System.nanoTime() - startedNanos)
        log.info(
            "전사 분석 적용 완료: noteId={}, runId={}, status={}, appliedCount={}, dropCount={}, noteLockElapsedMs={}, elapsedMs={}",
            command.noteId,
            command.runId,
            result.status,
            result.appliedOperationCount,
            result.dropCount,
            lockNanos / 1_000_000,
            (System.nanoTime() - startedNanos) / 1_000_000,
        )
        return result
    }

    private fun citedSegmentIds(command: ApplyTranscriptAnalysisRunCommand): Set<String> = command.deltas
        .flatMap { delta -> delta.citations + delta.results.flatMap { it.citations } }
        .map { it.segmentId }
        .toSet()

    private fun newProposalId(): String = TSID.Factory.getTsid().toString()

    private fun invalid(reason: TranscriptAnalysisRejectReason): Nothing =
        throw TranscriptAnalysisApplyInvalidException(reason)
}
