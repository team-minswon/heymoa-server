package com.heymoa.proposal.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunCompletedEvent
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunResult
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNoteMismatchException
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalChange
import com.heymoa.proposal.domain.ProposalCitation
import com.heymoa.proposal.domain.ProposalSemanticKey
import com.heymoa.proposal.domain.ProposalStatus
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.proposal.domain.operation.ApplyLimits
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.LedgerPlanContext
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.proposal.domain.operation.ProposalDraft
import com.heymoa.proposal.infra.TranscriptAnalysisApplyProperties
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
    private val contentValidator: ProposalContentValidator,
    private val properties: TranscriptAnalysisApplyProperties,
    private val metrics: TranscriptAnalysisMetrics,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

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
        validate(command, heads, sequences)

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
            plan.proposals.forEach(proposalRepository::saveProposal)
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
        eventPublisher.publishEvent(TranscriptAnalysisRunCompletedEvent(command.noteId, run.id))
        val result = runQueryDao.findResult(run)
        metrics.applied(System.nanoTime() - startedNanos)
        log.info(
            "전사 분석 적용 완료: noteId={}, runId={}, status={}, appliedCount={}, dropCount={}, noteLockMs={}, totalMs={}",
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

    private fun validate(
        command: ApplyTranscriptAnalysisRunCommand,
        heads: Map<String, Proposal>,
        sequences: Map<String, Long>,
    ) {
        if (command.deltas.size + command.drops.size > ApplyLimits.MAX_DELTAS) {
            invalid(TranscriptAnalysisRejectReason.DELTA_COUNT_EXCEEDED)
        }
        if (command.semanticUnitCount > ApplyLimits.MAX_SEMANTIC_UNITS) {
            invalid(TranscriptAnalysisRejectReason.SEMANTIC_UNIT_COUNT_EXCEEDED)
        }
        val targets = command.deltas.mapNotNull { it.target?.proposalId }
        if (targets.size != targets.toSet().size) invalid(TranscriptAnalysisRejectReason.TARGET_DUPLICATED)
        command.deltas.forEach { validate(it, heads, sequences, command) }
    }

    private fun validate(
        delta: ProposalDelta,
        heads: Map<String, Proposal>,
        sequences: Map<String, Long>,
        command: ApplyTranscriptAnalysisRunCommand,
    ) {
        val head = delta.target?.let { target ->
            val head = heads[target.proposalId] ?: invalid(TranscriptAnalysisRejectReason.TARGET_UNKNOWN)
            if (head.status != ProposalStatus.OPEN) invalid(TranscriptAnalysisRejectReason.TARGET_NOT_OPEN)
            if (head.key.revision != target.revision) invalid(TranscriptAnalysisRejectReason.TARGET_REVISION_MISMATCH)
            head
        }
        delta.operation.validate(delta, head)?.let(::invalid)
        metadata(delta.metadata)
        metadata(delta.proposalMetadata)
        delta.content?.let(contentValidator::invoke)
        citations(delta.citations, sequences, command)
        delta.results.forEach { result(it, sequences, command) }
        val keys = delta.results.map { ProposalSemanticKey.of(it.kind, it.content) }
        if (ProposalSemanticKey.hasDuplicate(keys)) invalid(TranscriptAnalysisRejectReason.RESULT_SEMANTIC_DUPLICATE)
    }

    private fun result(draft: ProposalDraft, sequences: Map<String, Long>, command: ApplyTranscriptAnalysisRunCommand) {
        contentValidator(draft.content)
        metadata(draft.proposalMetadata)
        citations(draft.citations, sequences, command)
    }

    private fun citations(
        citations: List<Citation>,
        sequences: Map<String, Long>,
        command: ApplyTranscriptAnalysisRunCommand,
    ) {
        if (citations.distinctBy { it.segmentId to it.role }.size != citations.size) {
            invalid(TranscriptAnalysisRejectReason.CITATION_DUPLICATED)
        }
        citations.forEach { citation ->
            metadata(citation.metadata)
            val sequence =
                sequences[citation.segmentId] ?: invalid(TranscriptAnalysisRejectReason.CITATION_SEGMENT_UNKNOWN)
            val allowed = if (citation.role == CitationRole.REFERENCES) {
                sequence <= command.toSequence
            } else {
                sequence in command.fromSequence..command.toSequence
            }
            if (!allowed) invalid(TranscriptAnalysisRejectReason.CITATION_SEQUENCE_OUT_OF_BATCH)
        }
    }

    private fun metadata(json: String) {
        if (json.toByteArray(Charsets.UTF_8).size > properties.metadataMaxSize.toBytes()) {
            invalid(TranscriptAnalysisRejectReason.METADATA_TOO_LARGE)
        }
    }

    private fun invalid(reason: TranscriptAnalysisRejectReason): Nothing =
        throw TranscriptAnalysisApplyInvalidException(reason)
}
