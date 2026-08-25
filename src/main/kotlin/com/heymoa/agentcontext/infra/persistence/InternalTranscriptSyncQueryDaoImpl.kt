package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.InternalTranscriptSyncQueryDao
import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import com.heymoa.agentcontext.application.dto.QInternalTranscriptSegmentProjection
import com.heymoa.agentcontext.application.dto.QInternalTranscriptUpdateProjection
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.QNote.Companion.note
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
import com.heymoa.transcription.domain.QTranscriptionSession.Companion.transcriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.Duration

@Repository
class InternalTranscriptSyncQueryDaoImpl(private val queryFactory: JPAQueryFactory, private val clock: Clock) :
    InternalTranscriptSyncQueryDao {
    override fun findActiveAndRecentlyEnded(endedWithin: Duration): List<InternalTranscriptUpdateProjection> =
        updateQuery()
            .where(stillRecording().or(recentlyEnded(endedWithin)))
            .groupBy(note.id, note.meetingStatus)
            .fetch()

    override fun findSegmentsAfter(
        noteId: String,
        after: Long,
        limit: Int,
    ): List<InternalTranscriptSegmentProjection> = queryFactory
        .select(
            QInternalTranscriptSegmentProjection(
                transcriptSegment.id,
                transcriptSegment.sequence,
                transcriptSegment.text,
                transcriptSegment.startedAtMs,
                transcriptSegment.endedAtMs,
                transcriptSegment.createdAt,
                transcriptSegment.speakerLabel,
            ),
        )
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId), transcriptSegment.sequence.gt(after))
        .orderBy(transcriptSegment.sequence.asc())
        .limit(limit.toLong())
        .fetch()

    override fun findUpdate(noteId: String): InternalTranscriptUpdateProjection? = updateQuery()
        .where(note.id.eq(noteId))
        .groupBy(note.id, note.meetingStatus)
        .fetchFirst()

    private fun updateQuery() = queryFactory
        .select(
            QInternalTranscriptUpdateProjection(
                note.id,
                transcriptSegment.sequence.max().coalesce(0L),
                note.meetingStatus.eq(MeetingStatus.ENDED),
            ),
        )
        .from(note)
        .leftJoin(transcriptSegment).on(transcriptSegment.noteId.eq(note.id))

    private fun stillRecording(): BooleanExpression = note.meetingStatus.eq(MeetingStatus.IN_PROGRESS)
        .and(
            JPAExpressions.selectOne()
                .from(transcriptionSession)
                .where(
                    transcriptionSession.noteId.eq(note.id),
                    transcriptionSession.status.eq(TranscriptionSessionStatus.ACTIVE)
                        .or(
                            transcriptionSession.status.eq(TranscriptionSessionStatus.READY)
                                .and(transcriptionSession.readyExpiresAt.gt(clock.instant())),
                        ),
                )
                .exists(),
        )

    private fun recentlyEnded(endedWithin: Duration): BooleanExpression = note.meetingStatus.eq(MeetingStatus.ENDED)
        .and(note.meetingEndedAt.gt(clock.instant().minus(endedWithin)))
}
