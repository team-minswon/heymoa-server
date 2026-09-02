package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunResult
import com.heymoa.contextclassification.application.exception.ContextApplyInvalidException
import com.heymoa.contextclassification.application.exception.TranscriptAnalysisRunNoteMismatchException
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateSemanticKey
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.ContextOutboxEvent
import com.heymoa.contextclassification.domain.Proposal
import com.heymoa.contextclassification.domain.ProposalChange
import com.heymoa.contextclassification.domain.ProposalCitation
import com.heymoa.contextclassification.domain.TranscriptAnalysisRunStatus
import com.heymoa.contextclassification.domain.operation.ApplyLimits
import com.heymoa.contextclassification.domain.operation.Citation
import com.heymoa.contextclassification.domain.operation.CitationRule
import com.heymoa.contextclassification.domain.operation.CitationRuleViolation
import com.heymoa.contextclassification.domain.operation.CreateOperation
import com.heymoa.contextclassification.domain.operation.DeltaField
import com.heymoa.contextclassification.domain.operation.LedgerPlanContext
import com.heymoa.contextclassification.domain.operation.ProposalDelta
import com.heymoa.contextclassification.domain.operation.ProposalDraft
import com.heymoa.contextclassification.domain.operation.TargetRule
import com.heymoa.contextclassification.infra.TranscriptAnalysisApplyProperties
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.text.Normalizer
import java.time.Clock

@Component
class ApplyTranscriptAnalysisRunHandler(
    private val noteRepository: NoteRepository,
    private val runRepository: TranscriptAnalysisRunRepository,
    private val runQueryDao: TranscriptAnalysisRunQueryDao,
    private val proposalRepository: ProposalRepository,
    private val outboxRepository: ContextOutboxEventRepository,
    private val proposalQueryDao: ProposalQueryDao,
    private val citedSegmentQueryDao: CitedSegmentQueryDao,
    private val contentValidator: ProposalContentValidator,
    private val properties: TranscriptAnalysisApplyProperties,
    private val metrics: TranscriptAnalysisMetrics,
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
            run.rejectionReason?.let { throw ContextApplyInvalidException(it) }
            return runQueryDao.findResult(run)
        }

        val batchSize = command.toSequence - command.fromSequence + 1
        if (citedSegmentQueryDao.countInRange(command.noteId, command.fromSequence, command.toSequence) != batchSize) {
            invalid(ContextApplyRejectReason.SEQUENCE_RANGE_INVALID)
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
                LedgerPlanContext(checkNotNull(change.id), head, ::newProposalId, sequences::getValue),
            )
            plan.proposals.forEach(proposalRepository::saveProposal)
            if (plan.proposals.isNotEmpty()) {
                outboxRepository.save(ContextOutboxEvent.forChange(command.noteId, run.id, checkNotNull(change.id)))
            }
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
        run.complete(clock.instant())
        val result = runQueryDao.findResult(run)
        if (result.status != TranscriptAnalysisRunStatus.REJECTED_OUTPUT) {
            outboxRepository.save(ContextOutboxEvent.forRun(command.noteId, run.id))
        }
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
            invalid(ContextApplyRejectReason.DELTA_COUNT_EXCEEDED)
        }
        if (command.semanticUnitCount > ApplyLimits.MAX_SEMANTIC_UNITS) {
            invalid(ContextApplyRejectReason.SEMANTIC_UNIT_COUNT_EXCEEDED)
        }
        val targets = command.deltas.mapNotNull { it.target?.proposalId }
        if (targets.size != targets.toSet().size) invalid(ContextApplyRejectReason.TARGET_DUPLICATED)
        command.deltas.forEach { validate(it, heads, sequences, command) }
    }

    private fun validate(
        delta: ProposalDelta,
        heads: Map<String, Proposal>,
        sequences: Map<String, Long>,
        command: ApplyTranscriptAnalysisRunCommand,
    ) {
        val operation = delta.operation
        val present = setOfNotNull(
            DeltaField.TARGET.takeIf { delta.target != null },
            DeltaField.KIND.takeIf { delta.kind != null },
            DeltaField.CONTENT.takeIf { delta.content != null },
            DeltaField.RESULTS.takeIf { delta.results.isNotEmpty() },
            DeltaField.CITATIONS.takeIf { delta.citations.isNotEmpty() },
        )
        val optional = setOf(DeltaField.RESULTS, DeltaField.CITATIONS)
        if ((present - operation.fields).isNotEmpty() || (operation.fields - present - optional).isNotEmpty()) {
            invalid(ContextApplyRejectReason.DELTA_FIELDS_INVALID)
        }
        metadata(delta.metadata)
        metadata(delta.proposalMetadata)
        val head = delta.target?.let { target ->
            val head = heads[target.proposalId] ?: invalid(ContextApplyRejectReason.TARGET_UNKNOWN)
            if (head.status != ContextCandidateStatus.OPEN) invalid(ContextApplyRejectReason.TARGET_NOT_OPEN)
            if (head.key.revision != target.revision) invalid(ContextApplyRejectReason.TARGET_REVISION_MISMATCH)
            if (operation.target == TargetRule.OPEN_QUESTION && head.kind != ContextCandidateKind.QUESTION) {
                invalid(ContextApplyRejectReason.TARGET_NOT_QUESTION)
            }
            head
        }
        if (DeltaField.CONTENT in operation.fields) {
            val content = contentValidator(checkNotNull(delta.content))
            if (operation.contentMustChange && content == nfc(checkNotNull(head).content)) {
                invalid(ContextApplyRejectReason.CONTENT_UNCHANGED)
            }
        }
        if (DeltaField.CITATIONS in
            operation.fields
        ) {
            citations(delta.citations, operation.citations, sequences, command)
        }
        if (delta.results.size !in operation.results) invalid(ContextApplyRejectReason.RESULT_COUNT_INVALID)
        delta.results.forEach { result(it, sequences, command) }
        val keys = delta.results.map { ContextCandidateSemanticKey.of(it.kind, it.content) }
        if (ContextCandidateSemanticKey.hasDuplicate(keys)) invalid(ContextApplyRejectReason.RESULT_SEMANTIC_DUPLICATE)
    }

    private fun result(draft: ProposalDraft, sequences: Map<String, Long>, command: ApplyTranscriptAnalysisRunCommand) {
        if (draft.kind == ContextCandidateKind.QUESTION) invalid(ContextApplyRejectReason.RESULT_KIND_QUESTION)
        contentValidator(draft.content)
        metadata(draft.proposalMetadata)
        citations(draft.citations, CreateOperation.citations, sequences, command)
    }

    private fun citations(
        citations: List<Citation>,
        rule: CitationRule,
        sequences: Map<String, Long>,
        command: ApplyTranscriptAnalysisRunCommand,
    ) {
        when (rule.check(citations.map { it.role })) {
            CitationRuleViolation.COUNT -> invalid(ContextApplyRejectReason.CITATION_COUNT_INVALID)
            CitationRuleViolation.ROLE_NOT_ALLOWED -> invalid(ContextApplyRejectReason.CITATION_ROLE_NOT_ALLOWED)
            CitationRuleViolation.ROLE_MISSING -> invalid(ContextApplyRejectReason.CITATION_ROLE_MISSING)
            null -> Unit
        }
        if (citations.distinctBy { it.segmentId to it.role }.size != citations.size) {
            invalid(ContextApplyRejectReason.CITATION_DUPLICATED)
        }
        citations.forEach { citation ->
            metadata(citation.metadata)
            val sequence = sequences[citation.segmentId] ?: invalid(ContextApplyRejectReason.CITATION_SEGMENT_UNKNOWN)
            val allowed = if (citation.role == ContextEvidenceRole.REFERENCES) {
                sequence <= command.toSequence
            } else {
                sequence in command.fromSequence..command.toSequence
            }
            if (!allowed) invalid(ContextApplyRejectReason.CITATION_SEQUENCE_OUT_OF_BATCH)
        }
    }

    private fun metadata(json: String) {
        if (json.toByteArray(Charsets.UTF_8).size > properties.metadataMaxSize.toBytes()) {
            invalid(ContextApplyRejectReason.METADATA_TOO_LARGE)
        }
    }

    private fun nfc(value: String) = Normalizer.normalize(value, Normalizer.Form.NFC)

    private fun invalid(reason: ContextApplyRejectReason): Nothing = throw ContextApplyInvalidException(reason)
}
