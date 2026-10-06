package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.MeetingReviewAccessHandler
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.common.application.reject
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.MeetingApprovalBasis
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.MeetingApprovalConflictReason
import com.heymoa.project.domain.Project
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class ReadMeetingApprovalBasisHandler(
    private val access: WorkspaceAccessHandler,
    private val notes: NoteRepository,
    private val projects: ProjectRepository,
    private val meetingAccess: MeetingReviewAccessHandler,
    private val reviews: MeetingReviewRepository,
    private val analyses: MeetingAnalysisRequestRepository,
    private val results: MeetingRelationsResultReader,
    private val approvals: MeetingApprovalRepository,
    private val recorded: MeetingApprovalResultQueryDao,
) {
    /** 같은 요청 재전송이면 저장한 결과를 돌려줍니다. 다른 본문·다른 요청 ID 의 재확정은 충돌입니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun replay(command: ApproveMeetingReviewCommand): MeetingApprovalResult? {
        val project = lock(command)
        val existing = approvals.findByNoteId(command.noteId) ?: approvals.findById(command.requestId) ?: return null
        existing.requireSameRequest(
            command.requestId,
            requireNotNull(project.id),
            command.noteId,
            command.requestedBy,
            command.requestBody,
        )
        return requireNotNull(recorded.find(existing.id))
    }

    /**
     * 검토본 판과 최신 분석 요청의 RELATIONS 성공만 봅니다. 분석 뒤 검토본을 고쳤거나 원장 명제가 검토본 뒤에 바뀌었다는
     * 이유로 거절하지 않습니다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(command: ApproveMeetingReviewCommand): MeetingApprovalBasis {
        val project = lock(command)
        val current = reviews.findByNoteIdForUpdate(command.noteId) ?: throw MeetingReviewNotFoundException()
        current.requireVersion(command.reviewRevision)
        val review = MeetingReviewSnapshot.of(current)
        val relations = analyses.findLatestByNoteIdRequesting(
            command.noteId,
            MeetingAnalysisRegion.RELATIONS,
        )?.callbackBody?.let(results::relations)
        reject(
            MeetingApprovalConflictReason.REVIEW_ID_MISMATCH to (review.id != command.reviewId),
            MeetingApprovalConflictReason.ANALYSIS_NOT_READY to (relations == null),
        ) { ProjectKnowledgeConflictException(it) }
        return MeetingApprovalBasis(project, review, requireNotNull(relations))
    }

    /** 권한 → 프로젝트 행 → 회의 순서로 잠급니다. 재전송과 최초 확정이 같은 순서를 밟아야 교착이 없습니다. */
    private fun lock(command: ApproveMeetingReviewCommand): Project {
        val projectId = notes.findById(command.noteId)?.projectId ?: throw NoteNotFoundException()
        val workspaceId = projects.findById(projectId)?.workspaceId ?: throw ProjectNotFoundException()
        access.requireMember(workspaceId, command.requestedBy)
        val project =
            projects.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) ?: throw ProjectNotFoundException()
        meetingAccess.lockNote(command.requestedBy, command.noteId)
        return project
    }
}
