package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentMeetingQueryDao
import com.heymoa.agentdelegation.application.dto.AgentMeeting
import com.heymoa.agentdelegation.application.dto.QAgentMeeting
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.transcription.infra.persistence.QTranscriptionSessionEntity.Companion.transcriptionSessionEntity
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class AgentMeetingQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentMeetingQueryDao {
    // 롤링 중 구 인스턴스가 시작한 회의는 열이 비어 있다 — 화면 목록처럼 첫 세션 시작 시각으로 채운다
    private val startedAt = Expressions.dateTimeTemplate(
        Instant::class.java,
        "coalesce({0}, {1})",
        noteEntity.meetingStartedAt,
        JPAExpressions.select(transcriptionSessionEntity.startedAt.min())
            .from(transcriptionSessionEntity)
            .where(transcriptionSessionEntity.noteId.eq(noteEntity.id)),
    )

    // 화면 목록(`NoteQueryDaoImpl`)과 같은 정렬 축. 저쪽은 메모리에서 정렬하지만 여기는 이어 읽기라 쿼리가 정렬한다
    private val sortedAt = Expressions.dateTimeTemplate(
        Instant::class.java,
        "coalesce({0}, {1})",
        startedAt,
        noteEntity.createdAt,
    )

    override fun findMeetings(
        projectId: String,
        limit: Long,
        afterSortedAt: Instant?,
        afterId: String?,
    ): List<AgentMeeting> = queryFactory
        .select(
            QAgentMeeting(
                noteEntity.id,
                noteEntity.title,
                noteEntity.meetingStatus,
                sortedAt,
                startedAt,
                noteEntity.createdAt,
                noteEntity.meetingEndedAt,
                JPAExpressions.select(transcriptSegment.count())
                    .from(transcriptSegment)
                    .where(transcriptSegment.noteId.eq(noteEntity.id)),
            ),
        )
        .from(noteEntity)
        .where(noteEntity.projectId.eq(projectId), olderThan(afterSortedAt, afterId))
        .orderBy(sortedAt.desc(), noteEntity.id.desc())
        .limit(limit)
        .fetch()

    private fun olderThan(afterSortedAt: Instant?, afterId: String?): BooleanExpression? {
        if (afterSortedAt == null || afterId == null) return null
        return sortedAt.lt(afterSortedAt).or(sortedAt.eq(afterSortedAt).and(noteEntity.id.lt(afterId)))
    }
}
