package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewAccessHandler
import com.heymoa.analysis.application.ReadMeetingAnalysisSourceHandler
import com.heymoa.analysis.application.ReadMeetingRelationsReadinessHandler
import com.heymoa.analysis.application.ReadMeetingReviewSnapshotHandler
import com.heymoa.analysis.domain.MeetingRelationsReadiness
import com.heymoa.common.domain.reject
import com.heymoa.project.application.dto.MeetingApprovalBasis
import com.heymoa.project.application.dto.MeetingApprovalBasisCommand
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.MeetingApprovalConflictReason
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.infra.ai.ProjectComparisonApprovalReader
import com.heymoa.project.infra.ai.ProjectComparisonRequestReader
import com.heymoa.project.infra.ai.ProjectComparisonRequestWriter
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class ReadMeetingApprovalBasisHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val meetingAccess: MeetingReviewAccessHandler,
    private val meetings: ReadMeetingAnalysisSourceHandler,
    private val reviews: ReadMeetingReviewSnapshotHandler,
    private val relations: ReadMeetingRelationsReadinessHandler,
    private val requests: ProjectAnalysisRequestRepository,
    private val knowledge: ReadProjectKnowledgeHandler,
    private val inputs: ProjectComparisonRequestReader,
    private val writer: ProjectComparisonRequestWriter,
    private val results: ProjectComparisonApprovalReader,
    private val approvals: MeetingApprovalRepository,
    private val recorded: MeetingApprovalResultQueryDao,
) {
    /** 같은 요청 재전송이면 저장한 결과를 돌려줍니다. 다른 본문·다른 요청 ID 의 재확정은 충돌입니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun replay(command: MeetingApprovalBasisCommand, requestId: String, requestBody: String): MeetingApprovalResult? {
        lock(command)
        val existing = approvals.findByNoteId(command.noteId) ?: approvals.findById(requestId) ?: return null
        existing.requireSameRequest(requestId, command.projectId, command.noteId, command.requestedBy, requestBody)
        return requireNotNull(recorded.find(existing.id))
    }

    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(command: MeetingApprovalBasisCommand): MeetingApprovalBasis {
        val project = lock(command)
        reject(
            MeetingApprovalConflictReason.PROJECT_VERSION_CHANGED to (
                project.descriptionRevision != command.descriptionRevision ||
                    project.approvalVersion != command.approvalVersion
                ),
        ) { ProjectKnowledgeConflictException(it) }
        val source = meetings(command.requestedBy, command.noteId)
        reject(
            MeetingApprovalConflictReason.NOTE_PROJECT_MISMATCH to (source.projectId != command.projectId),
        ) { ProjectKnowledgeConflictException(it) }
        val review = reviews(command.noteId, command.reviewRevision, source)
        val request = requests.findByIdForUpdate(command.comparisonRequestId)
        reject(
            MeetingApprovalConflictReason.REVIEW_ID_MISMATCH to (review.id != command.reviewId),
            MeetingApprovalConflictReason.COMPARISON_REQUEST_UNKNOWN to (request == null),
        ) { ProjectKnowledgeConflictException(it) }
        requireNotNull(request)
        val readiness = relations(command.noteId, review.revision)
        reject(readiness to (readiness != MeetingRelationsReadiness.READY)) { ProjectKnowledgeConflictException(it) }
        val result = request.callbackBody?.let(results::read)
        reject(
            MeetingApprovalConflictReason.COMPARISON_REQUEST_MISMATCH to (
                request.purpose != ProjectAnalysisPurpose.COMPARISON || request.projectId != command.projectId ||
                    request.noteId != command.noteId || request.reviewId != command.reviewId ||
                    request.reviewRevision != command.reviewRevision ||
                    request.descriptionRevision != command.descriptionRevision ||
                    request.approvalVersion != command.approvalVersion || request.runId != command.comparisonRunId
                ),
            MeetingApprovalConflictReason.COMPARISON_RESULT_MISSING to (result == null),
            MeetingApprovalConflictReason.COMPARISON_RESULT_MISMATCH to (
                result != null && (
                    result.runId != request.runId || result.inputVersion != request.inputVersion ||
                        result.resultVersion != command.comparisonResultVersion
                    )
                ),
        ) { ProjectKnowledgeConflictException(it) }
        val snapshot = knowledge(command.requestedBy, command.workspaceId, command.projectId, command.approvalVersion)
        val currentBody = writer.write(request.id, snapshot, source, review)
        reject(
            MeetingApprovalConflictReason.SOURCE_CHANGED to !inputs.sameInputs(request.requestBody, currentBody),
        ) { ProjectKnowledgeConflictException(it) }
        return MeetingApprovalBasis(project, source, review, request)
    }

    /** 권한 → 프로젝트 행 → 회의 순서로 잠급니다. 재전송과 최초 확정이 같은 순서를 밟아야 교착이 없습니다. */
    private fun lock(command: MeetingApprovalBasisCommand): Project {
        access.requireMember(command.workspaceId, command.requestedBy)
        val project = projects.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        meetingAccess.lockNote(command.requestedBy, command.noteId)
        return project
    }
}
