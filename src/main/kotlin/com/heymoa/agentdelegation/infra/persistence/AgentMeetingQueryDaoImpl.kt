package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentMeetingQueryDao
import com.heymoa.agentdelegation.application.dto.AgentMeeting
import com.heymoa.agentdelegation.application.dto.QAgentMeeting
import com.heymoa.note.domain.QNote.Companion.note
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AgentMeetingQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentMeetingQueryDao {
    // 화면 목록(`NoteQueryDaoImpl`)과 같은 정렬 축. 저쪽은 메모리에서 정렬하지만 여기는 이어 읽기라 쿼리가 정렬한다
    private val sortedAt = Expressions.dateTimeTemplate(
        Instant::class.java,
        "coalesce({0}, {1})",
        note.meetingStartedAt,
        note.createdAt,
    )

    override fun findMeetings(
        projectId: String,
        limit: Long,
        afterSortedAt: Instant?,
        afterId: String?,
    ): List<AgentMeeting> = queryFactory
        .select(
            QAgentMeeting(
                note.id,
                note.title,
                note.meetingStatus,
                sortedAt,
                note.meetingStartedAt,
                note.createdAt,
                note.meetingEndedAt,
            ),
        )
        .from(note)
        .where(note.projectId.eq(projectId), olderThan(afterSortedAt, afterId))
        .orderBy(sortedAt.desc(), note.id.desc())
        .limit(limit)
        .fetch()

    private fun olderThan(afterSortedAt: Instant?, afterId: String?): BooleanExpression? {
        if (afterSortedAt == null || afterId == null) return null
        return sortedAt.lt(afterSortedAt).or(sortedAt.eq(afterSortedAt).and(note.id.lt(afterId)))
    }
}
