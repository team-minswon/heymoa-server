package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.TranscriptAnalysisSnapshotQueryDao
import com.heymoa.contextclassification.application.dto.NoteTranscriptStateProjection
import com.heymoa.contextclassification.application.dto.QNoteTranscriptStateProjection
import com.heymoa.contextclassification.application.dto.QTranscriptSnapshotSegment
import com.heymoa.contextclassification.application.dto.TranscriptSnapshotSegment
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.QNote.Companion.note
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class TranscriptAnalysisSnapshotQueryDaoImpl(private val queryFactory: JPAQueryFactory) :
    TranscriptAnalysisSnapshotQueryDao {
    override fun findNoteState(noteId: String): NoteTranscriptStateProjection? = queryFactory
        .select(
            QNoteTranscriptStateProjection(
                note.meetingStatus.eq(MeetingStatus.ENDED),
                JPAExpressions.select(transcriptSegment.sequence.max().coalesce(0L))
                    .from(transcriptSegment)
                    .where(transcriptSegment.noteId.eq(note.id)),
            ),
        )
        .from(note)
        .where(note.id.eq(noteId))
        .fetchOne()

    override fun findSegments(noteId: String, fromSequence: Long, toSequence: Long): List<TranscriptSnapshotSegment> =
        queryFactory
            .select(
                QTranscriptSnapshotSegment(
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
}
