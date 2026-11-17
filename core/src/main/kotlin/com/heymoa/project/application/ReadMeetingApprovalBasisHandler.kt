package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.MeetingReviewAccessHandler
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.ReadMeetingAnalysisFlowHandler
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.MeetingApprovalBasis
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.MeetingApprovalConflictReason
import com.heymoa.project.domain.Project
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.application.reject
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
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
    private val flows: ReadMeetingAnalysisFlowHandler,
    private val approvals: MeetingApprovalRepository,
    private val recorded: MeetingApprovalResultQueryDao,
) {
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

    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(command: ApproveMeetingReviewCommand): MeetingApprovalBasis {
        val project = lock(command)
        val current = reviews.findByNoteIdForUpdate(command.noteId) ?: throw MeetingReviewNotFoundException()
        current.requireVersion(command.reviewRevision)
        val review = MeetingReviewSnapshot.of(current)
        val primary = analyses.findLatestPrimaryByNoteId(command.noteId)
        val reviewable = primary != null && flows.statusOf(primary) == MeetingAnalysisFlowStatus.REVIEWABLE
        reject(
            MeetingApprovalConflictReason.REVIEW_ID_MISMATCH to (review.id != command.reviewId),
            MeetingApprovalConflictReason.ANALYSIS_NOT_READY to
                (!reviewable || flows.relationsPending(command.noteId)),
        ) { ProjectKnowledgeConflictException(it) }
        val relations = flows.currentRequest(command.noteId, MeetingAnalysisRegion.RELATIONS)
            ?.callbackBody?.let(results::relations) ?: MeetingRelationsResult(emptyList(), emptyList())
        return MeetingApprovalBasis(project, review, relations)
    }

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
