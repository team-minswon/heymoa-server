package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.InternalTranscriptSyncQueryDao
import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import com.heymoa.agentcontext.application.dto.QInternalTranscriptSegmentProjection
import com.heymoa.agentcontext.application.dto.QInternalTranscriptUpdateProjection
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.QTranscriptionSessionEntity.Companion.transcriptionSessionEntity
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.Duration
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class InternalTranscriptSyncQueryDaoImpl(private val queryFactory: JPAQueryFactory, private val clock: Clock) :
    InternalTranscriptSyncQueryDao {
    override fun findActiveAndRecentlyEnded(
        endedWithin: Duration,
        followedNoteIds: Collection<String>,
    ): List<InternalTranscriptUpdateProjection> {
        val listed = stillRecording().or(recentlyEnded(endedWithin))
        return updateQuery()
            .where(if (followedNoteIds.isEmpty()) listed else listed.or(noteEntity.id.`in`(followedNoteIds)))
            .fetch()
    }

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
        .where(noteEntity.id.eq(noteId))
        .fetchFirst()

    private fun updateQuery() = queryFactory
        .select(
            QInternalTranscriptUpdateProjection(
                noteEntity.id,
                Expressions.asNumber(lastSequence()).coalesce(0L),
                noteEntity.meetingStatus.eq(MeetingStatus.ENDED),
            ),
        )
        .from(noteEntity)

    // 회의마다 따로 묻는다. (note_id, sequence) 유일 인덱스의 끝 한 칸만 읽어서 회의 길이와 무관하다.
    // 발화를 JOIN 해 GROUP BY 로 max 를 구하면 녹음 중인 회의의 발화를 전부 훑는다.
    private fun lastSequence() = JPAExpressions
        .select(transcriptSegment.sequence.max())
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteEntity.id))

    private fun stillRecording(): BooleanExpression = noteEntity.meetingStatus.eq(MeetingStatus.IN_PROGRESS)
        .and(
            JPAExpressions.selectOne()
                .from(transcriptionSessionEntity)
                .where(
                    transcriptionSessionEntity.noteId.eq(noteEntity.id),
                    transcriptionSessionEntity.status.eq(TranscriptionSessionStatus.ACTIVE)
                        .or(
                            transcriptionSessionEntity.status.eq(TranscriptionSessionStatus.READY)
                                .and(transcriptionSessionEntity.readyExpiresAt.gt(clock.instant())),
                        ),
                )
                .exists(),
        )

    private fun recentlyEnded(endedWithin: Duration): BooleanExpression =
        noteEntity.meetingStatus.eq(MeetingStatus.ENDED)
            .and(noteEntity.meetingEndedAt.gt(clock.instant().minus(endedWithin)))
}
