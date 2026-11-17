package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.diarization.infra.persistence.QSegmentSpeakerAssignmentEntity.Companion.segmentSpeakerAssignmentEntity as segmentSpeakerAssignment
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class TranscriptQueryDaoImpl(private val queryFactory: JPAQueryFactory) : TranscriptQueryDao {
    private val projection = QTranscriptSegmentRow(
        transcriptSegment.id,
        transcriptSegment.transcriptionSessionId,
        transcriptSegment.sequence,
        transcriptSegment.text,
        transcriptSegment.startedAtMs,
        transcriptSegment.endedAtMs,
        transcriptSegment.speakerLabel,
        segmentSpeakerAssignment.participantId,
    )

    override fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection> = queryFactory
        .select(projection)
        .from(transcriptSegment)
        .leftJoin(segmentSpeakerAssignment)
        .on(segmentSpeakerAssignment.segmentId.eq(transcriptSegment.id))
        .where(transcriptSegment.noteId.eq(noteId))
        .orderBy(transcriptSegment.startedAtMs.asc(), transcriptSegment.sequence.asc())
        .fetch()
        .map { it.toProjection() }

    override fun findAfter(
        noteId: String,
        afterStartedAtMs: Long,
        afterSequence: Long,
        limit: Long?,
    ): List<TranscriptSegmentProjection> = queryFactory
        .select(projection)
        .from(transcriptSegment)
        .leftJoin(segmentSpeakerAssignment)
        .on(segmentSpeakerAssignment.segmentId.eq(transcriptSegment.id))
        .where(
            transcriptSegment.noteId.eq(noteId),
            Expressions.booleanTemplate(
                "({0}, {1}) > ({2}, {3})",
                transcriptSegment.startedAtMs,
                transcriptSegment.sequence,
                afterStartedAtMs,
                afterSequence,
            ),
        )
        .orderBy(transcriptSegment.startedAtMs.asc(), transcriptSegment.sequence.asc())
        .apply { if (limit != null) limit(limit) }
        .fetch()
        .map { it.toProjection() }

    override fun findSegmentIdsByNoteId(noteId: String): List<String> = queryFactory
        .select(transcriptSegment.id)
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId))
        .fetch()
}
