package com.heymoa.proposal.infra.persistence

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.proposal.application.TranscriptAnalysisSnapshotQueryDao
import com.heymoa.proposal.application.dto.NoteTranscriptStateProjection
import com.heymoa.proposal.application.dto.TranscriptSnapshotSegment
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class TranscriptAnalysisSnapshotQueryDaoImpl(private val queryFactory: JPAQueryFactory) :
    TranscriptAnalysisSnapshotQueryDao {
    override fun findNoteState(noteId: String): NoteTranscriptStateProjection? = queryFactory
        .select(
            QNoteTranscriptStateRow(
                noteEntity.meetingStatus.eq(MeetingStatus.ENDED),
                JPAExpressions.select(transcriptSegment.sequence.max().coalesce(0L))
                    .from(transcriptSegment)
                    .where(transcriptSegment.noteId.eq(noteEntity.id)),
                noteEntity.language,
            ),
        )
        .from(noteEntity)
        .where(noteEntity.id.eq(noteId))
        .fetchOne()
        ?.toProjection()

    override fun findSegments(noteId: String, fromSequence: Long, toSequence: Long): List<TranscriptSnapshotSegment> =
        queryFactory
            .select(
                QTranscriptSnapshotSegmentRow(
                    transcriptSegment.id,
                    transcriptSegment.sequence,
                    transcriptSegment.text,
                    transcriptSegment.startedAtMs,
                    transcriptSegment.endedAtMs,
                ),
            )
            .from(transcriptSegment)
            .where(transcriptSegment.noteId.eq(noteId), transcriptSegment.sequence.between(fromSequence, toSequence))
            .orderBy(transcriptSegment.sequence.asc())
            .fetch()
            .map { it.toProjection() }
}
