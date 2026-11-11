package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentMeetingQueryDao
import com.heymoa.agentdelegation.application.dto.AgentMeeting
import com.heymoa.agentdelegation.application.dto.AgentNoteScope
import com.heymoa.note.infra.persistence.NoteSortExpressions
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.project.infra.persistence.QProjectEntity.Companion.projectEntity
import com.heymoa.transcription.infra.persistence.QTranscriptionSessionEntity.Companion.transcriptionSessionEntity
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class AgentMeetingQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AgentMeetingQueryDao {
    private val startedAt = NoteSortExpressions.startedAt
    private val sortedAt = NoteSortExpressions.sortedAt

    override fun findMeetings(
        projectId: String,
        limit: Long,
        afterSortedAt: Instant?,
        afterId: String?,
    ): List<AgentMeeting> = queryFactory
        .select(
            QAgentMeetingRow(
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
                noteEntity.meetingStartedAt,
            ),
        )
        .from(noteEntity)
        .where(noteEntity.projectId.eq(projectId), olderThan(afterSortedAt, afterId))
        .orderBy(sortedAt.desc(), noteEntity.id.desc())
        .limit(limit)
        .fetch()
        .map { it.toProjection() }

    override fun findNoteScope(workspaceId: String, projectId: String?): List<AgentNoteScope> = queryFactory
        .select(QAgentNoteScopeRow(noteEntity.id, noteEntity.projectId, noteEntity.title))
        .from(noteEntity)
        .join(projectEntity).on(projectEntity.id.eq(noteEntity.projectId))
        .where(projectEntity.workspaceId.eq(workspaceId), projectId?.let(noteEntity.projectId::eq))
        .fetch()
        .map { it.toProjection() }

    private fun olderThan(afterSortedAt: Instant?, afterId: String?): BooleanExpression? {
        if (afterSortedAt == null || afterId == null) return null
        return sortedAt.lt(afterSortedAt).or(sortedAt.eq(afterSortedAt).and(noteEntity.id.lt(afterId)))
    }
}
