package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.TranscriptAnalysisRunQueryDao
import com.heymoa.proposal.application.dto.TranscriptAnalysisPublishBacklogProjection
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunResult
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.proposal.domain.operation.ApplyLimits
import com.heymoa.proposal.domain.operation.ResolveOperation
import com.heymoa.shared.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.proposal.infra.persistence.QProposalChangeEntity.Companion.proposalChangeEntity as proposalChange
import com.heymoa.proposal.infra.persistence.QProposalEntity.Companion.proposalEntity as proposal
import com.heymoa.proposal.infra.persistence.QTranscriptAnalysisRunEntity.Companion.transcriptAnalysisRunEntity as transcriptAnalysisRun
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class TranscriptAnalysisRunQueryDaoImpl(private val queryFactory: JPAQueryFactory) : TranscriptAnalysisRunQueryDao {
    override fun findResult(run: TranscriptAnalysisRun): TranscriptAnalysisRunResult {
        val summary = summarize(listOf(run)).getValue(run.id)
        return TranscriptAnalysisRunResult(
            runId = run.id,
            noteId = run.noteId,
            status = run.status(summary.changeCount),
            rejectionReason = run.rejectionReason,
            appliedOperationCount = summary.changeCount,
            appliedSemanticUnitCount = summary.semanticUnitCount,
            appliedAt = run.completedAt.takeIf { run.rejectionReason == null },
            dropCount = run.dropReasons.size,
            proposalIds = summary.proposalIds,
        )
    }

    override fun findAppliedRanges(noteId: String): List<TranscriptAnalysisRunRangeProjection> {
        val runs = queryFactory
            .selectFrom(transcriptAnalysisRun)
            .where(
                transcriptAnalysisRun.noteId.eq(noteId),
                transcriptAnalysisRun.completedAt.isNotNull,
                transcriptAnalysisRun.rejectionReason.isNull,
            )
            .orderBy(
                transcriptAnalysisRun.startSequence.asc(),
                transcriptAnalysisRun.endSequence.asc(),
                transcriptAnalysisRun.id.asc(),
            )
            .fetch()
            .map { it.toDomain() }
        if (runs.isEmpty()) return emptyList()
        val summaries = summarize(runs)
        val boundaries = runs.flatMap { listOf(it.startSequence, it.endSequence) }.toSet()
        val segments = queryFactory
            .select(
                QSegmentTimeRow(
                    transcriptSegment.sequence,
                    transcriptSegment.startedAtMs,
                    transcriptSegment.endedAtMs,
                ),
            )
            .from(transcriptSegment)
            .where(transcriptSegment.noteId.eq(noteId), transcriptSegment.sequence.`in`(boundaries))
            .fetch()
            .associateBy { it.sequence }
        return runs.mapNotNull { run ->
            val summary = summaries.getValue(run.id)
            val status = run.status(summary.changeCount)
            if (status != TranscriptAnalysisRunStatus.APPLIED &&
                status != TranscriptAnalysisRunStatus.PARTIAL_RECORDED
            ) {
                return@mapNotNull null
            }
            val from = segments[run.startSequence] ?: return@mapNotNull null
            val to = segments[run.endSequence] ?: return@mapNotNull null
            TranscriptAnalysisRunRangeProjection(
                runId = run.id,
                fromSequence = run.startSequence,
                toSequence = run.endSequence,
                fromStartedAtMs = from.startedAtMs,
                toEndedAtMs = to.endedAtMs,
                applyStatus = status,
                rawDeltaSaturated = summary.changeCount + run.dropReasons.size == ApplyLimits.MAX_DELTAS,
                semanticUnitSaturated = summary.semanticUnitCount == ApplyLimits.MAX_SEMANTIC_UNITS ||
                    TranscriptAnalysisDropReason.SEMANTIC_UNIT_LIMIT.name in run.dropReasons,
                appliedAt = checkNotNull(run.completedAt),
            )
        }
    }

    override fun findPublishBacklog(): TranscriptAnalysisPublishBacklogProjection = checkNotNull(
        queryFactory
            .select(
                QTranscriptAnalysisPublishBacklogRow(
                    transcriptAnalysisRun.count(),
                    transcriptAnalysisRun.completedAt.min(),
                ),
            )
            .from(transcriptAnalysisRun)
            .where(
                transcriptAnalysisRun.completedAt.isNotNull,
                transcriptAnalysisRun.rejectionReason.isNull,
                transcriptAnalysisRun.publishedAt.isNull,
            )
            .fetchOne(),
    ).toProjection()

    private fun summarize(runs: List<TranscriptAnalysisRun>): Map<String, RunSummary> {
        val changes = queryFactory
            .select(
                QProposalChangeSummaryRow(
                    proposalChange.id,
                    proposalChange.operation,
                    proposalChange.sourceProposalId,
                    proposalChange.runId,
                ),
            )
            .from(proposalChange)
            .where(proposalChange.runId.`in`(runs.map { it.id }))
            .orderBy(proposalChange.id.asc())
            .fetch()
        val createdByChange = if (changes.isEmpty()) {
            emptyMap()
        } else {
            queryFactory
                .select(QProposalOriginRow(proposal.key.proposalId, proposal.originChangeId))
                .from(proposal)
                .where(proposal.originChangeId.`in`(changes.map { it.changeId }))
                .orderBy(proposal.originChangeId.asc(), proposal.key.revision.asc(), proposal.id.asc())
                .fetch()
                .groupBy({ it.originChangeId }, { it.proposalId })
        }
        val byRun = changes.groupBy { it.runId }
        return runs.associate { run ->
            val runChanges = byRun[run.id].orEmpty()
            run.id to RunSummary(
                changeCount = runChanges.size,
                semanticUnitCount = runChanges.sumOf { change ->
                    val created = createdByChange[change.changeId].orEmpty()
                    if (change.operation == ResolveOperation.name) created.size - 1 else 1
                },
                proposalIds = runChanges.flatMap { change ->
                    listOfNotNull(change.sourceProposalId) + createdByChange[change.changeId].orEmpty()
                }.distinct(),
            )
        }
    }

    private data class RunSummary(val changeCount: Int, val semanticUnitCount: Int, val proposalIds: List<String>)
}
