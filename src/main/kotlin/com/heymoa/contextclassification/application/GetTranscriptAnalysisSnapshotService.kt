package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ProposalHeadProjection
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisSnapshot
import com.heymoa.contextclassification.application.dto.TranscriptSnapshotSegment
import com.heymoa.contextclassification.application.exception.TranscriptAnalysisSnapshotRangeInvalidException
import com.heymoa.contextclassification.infra.TranscriptAnalysisSnapshotProperties
import com.heymoa.note.application.exception.NoteNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.text.Normalizer

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class GetTranscriptAnalysisSnapshotService(
    private val snapshotQueryDao: TranscriptAnalysisSnapshotQueryDao,
    private val proposalQueryDao: ProposalQueryDao,
    private val properties: TranscriptAnalysisSnapshotProperties,
) {
    operator fun invoke(
        noteId: String,
        afterSequence: Long,
        toSequence: Long,
        contextFromSequence: Long?,
    ): TranscriptAnalysisSnapshot {
        val state = snapshotQueryDao.findNoteState(noteId) ?: throw NoteNotFoundException()
        val segments = snapshotQueryDao.findSegments(noteId, contextFromSequence ?: afterSequence + 1, toSequence)
        val contextWindow = segments.filter { it.sequence <= afterSequence }
        val batch = segments.filter { it.sequence > afterSequence }
        if (
            afterSequence < 0 || toSequence <= afterSequence ||
            (contextFromSequence != null && (contextFromSequence < 1 || contextFromSequence > afterSequence)) ||
            contextWindow.size > properties.maxContextSegments ||
            !isExactRange(contextWindow, contextFromSequence, afterSequence) ||
            !isExactRange(batch, afterSequence + 1, toSequence) ||
            contextWindow.sumOf { codePoints(it.text) } > properties.maxContextCodePoints
        ) {
            throw TranscriptAnalysisSnapshotRangeInvalidException()
        }
        val heads = proposalQueryDao.findOpenHeads(noteId)
        val lastCited = proposalQueryDao.findLastCitedSequences(heads.map { it.key.proposalId })
        return TranscriptAnalysisSnapshot(
            noteId = noteId,
            afterSequence = afterSequence,
            toSequence = toSequence,
            maxSequence = state.maxSequence,
            meetingEnded = state.meetingEnded,
            boundarySequence = state.maxSequence.takeIf { state.meetingEnded },
            contextWindow = contextWindow,
            batch = batch,
            proposals = heads.map { head ->
                ProposalHeadProjection(
                    proposalId = head.key.proposalId,
                    revision = head.key.revision,
                    kind = head.kind,
                    status = head.status,
                    closeReason = head.closeReason,
                    content = head.content,
                    originSequence = head.originSequence,
                    lastCitedSequence = lastCited[head.key.proposalId] ?: head.originSequence,
                    aiSemanticRevisionCount = (head.key.revision - 1).toInt(),
                )
            },
        )
    }

    private fun isExactRange(segments: List<TranscriptSnapshotSegment>, from: Long?, to: Long): Boolean {
        if (from == null) return segments.isEmpty()
        if (to - from + 1 != segments.size.toLong()) return false
        return segments.withIndex().all { (index, segment) -> segment.sequence == from + index }
    }

    private fun codePoints(text: String): Int = Normalizer.normalize(text, Normalizer.Form.NFC).let {
        it.codePointCount(0, it.length)
    }
}
