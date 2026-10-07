package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.InternalAgentContextQueryDao
import com.heymoa.agentcontext.application.dto.InternalNoteHeaderProjection
import com.heymoa.agentcontext.application.dto.InternalWorkspaceNoteProjection
import com.heymoa.agentcontext.application.dto.QInternalNoteHeaderProjection
import com.heymoa.agentcontext.application.dto.QInternalWorkspaceNoteProjection
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.QAnalysisJob.Companion.analysisJob
import com.heymoa.analysis.domain.QMeetingReview.Companion.meetingReview
import com.heymoa.note.domain.QNote.Companion.note
import com.heymoa.project.domain.QProject.Companion.project
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class InternalAgentContextQueryDaoImpl(private val queryFactory: JPAQueryFactory) : InternalAgentContextQueryDao {
    override fun findNotesByWorkspaceId(workspaceId: String): List<InternalWorkspaceNoteProjection> = queryFactory
        .select(
            QInternalWorkspaceNoteProjection(
                note.id,
                note.title,
                note.meetingStatus,
                note.createdAt,
                // 구형 성공 분석이나 검토본(새 흐름 분석 성공이 만든다)이 있으면 분석이 있다
                JPAExpressions.selectOne()
                    .from(analysisJob)
                    .where(
                        analysisJob.noteId.eq(note.id),
                        analysisJob.status.eq(AnalysisJobStatus.SUCCEEDED),
                    )
                    .exists()
                    .or(
                        JPAExpressions.selectOne().from(meetingReview).where(meetingReview.noteId.eq(note.id)).exists(),
                    ),
            ),
        )
        .from(note)
        .join(project).on(project.id.eq(note.projectId))
        .where(project.workspaceId.eq(workspaceId))
        .orderBy(note.createdAt.desc(), note.id.desc())
        .fetch()

    override fun findNoteHeaderById(noteId: String): InternalNoteHeaderProjection? = queryFactory
        .select(QInternalNoteHeaderProjection(note.id, note.title, note.meetingStatus, note.projectId))
        .from(note)
        .where(note.id.eq(noteId))
        .fetchFirst()
}
