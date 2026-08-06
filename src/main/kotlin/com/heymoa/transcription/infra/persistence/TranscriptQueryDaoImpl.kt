package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.QTranscriptSegmentProjection
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
import com.heymoa.transcription.domain.QTranscriptionSession.Companion.transcriptionSession
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class TranscriptQueryDaoImpl(private val queryFactory: JPAQueryFactory) : TranscriptQueryDao {
    private val projection = QTranscriptSegmentProjection(
        transcriptSegment.id,
        transcriptSegment.transcriptionSessionId,
        transcriptSegment.sequence,
        transcriptSegment.text,
        transcriptSegment.startedAtMs,
        transcriptSegment.endedAtMs,
    )

    override fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection> = queryFactory
        .select(projection)
        .from(transcriptSegment)
        .join(transcriptionSession)
        .on(transcriptSegment.transcriptionSessionId.eq(transcriptionSession.id))
        .where(transcriptionSession.noteId.eq(noteId))
        .orderBy(
            transcriptionSession.startedAt.asc().nullsFirst(),
            transcriptionSession.id.asc(),
            transcriptSegment.sequence.asc(),
        )
        .fetch()

    override fun findSegmentIdsByNoteId(noteId: String): List<String> = queryFactory
        .select(transcriptSegment.id)
        .from(transcriptSegment)
        .join(transcriptionSession)
        .on(transcriptSegment.transcriptionSessionId.eq(transcriptionSession.id))
        .where(transcriptionSession.noteId.eq(noteId))
        .fetch()
}
