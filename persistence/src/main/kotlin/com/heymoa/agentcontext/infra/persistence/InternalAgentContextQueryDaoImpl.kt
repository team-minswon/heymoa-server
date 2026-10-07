package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.InternalAgentContextQueryDao
import com.heymoa.agentcontext.application.dto.InternalNoteHeaderProjection
import com.heymoa.agentcontext.application.dto.InternalWorkspaceNoteProjection
import com.heymoa.agentcontext.application.dto.QInternalNoteHeaderProjection
import com.heymoa.agentcontext.application.dto.QInternalWorkspaceNoteProjection
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.project.domain.QProject.Companion.project
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.analysis.infra.persistence.QAnalysisJobEntity.Companion.analysisJobEntity as analysisJob
import com.heymoa.analysis.infra.persistence.QMeetingReviewEntity.Companion.meetingReviewEntity as meetingReview

@Repository
class InternalAgentContextQueryDaoImpl(private val queryFactory: JPAQueryFactory) : InternalAgentContextQueryDao {
    override fun findNotesByWorkspaceId(workspaceId: String): List<InternalWorkspaceNoteProjection> = queryFactory
        .select(
            QInternalWorkspaceNoteProjection(
                noteEntity.id,
                noteEntity.title,
                noteEntity.meetingStatus,
                noteEntity.createdAt,
                // 구형 성공 분석이나 검토본(새 흐름 분석 성공이 만든다)이 있으면 분석이 있다
                JPAExpressions.selectOne()
                    .from(analysisJob)
                    .where(
                        analysisJob.noteId.eq(noteEntity.id),
                        analysisJob.status.eq(AnalysisJobStatus.SUCCEEDED),
                    )
                    .exists()
                    .or(
                        JPAExpressions.selectOne().from(
                            meetingReview,
                        ).where(meetingReview.noteId.eq(noteEntity.id)).exists(),
                    ),
            ),
        )
        .from(noteEntity)
        .join(project).on(project.id.eq(noteEntity.projectId))
        .where(project.workspaceId.eq(workspaceId))
        .orderBy(noteEntity.createdAt.desc(), noteEntity.id.desc())
        .fetch()

    override fun findNoteHeaderById(noteId: String): InternalNoteHeaderProjection? = queryFactory
        .select(
            QInternalNoteHeaderProjection(
                noteEntity.id,
                noteEntity.title,
                noteEntity.meetingStatus,
                noteEntity.projectId,
            ),
        )
        .from(noteEntity)
        .where(noteEntity.id.eq(noteId))
        .fetchFirst()
}
