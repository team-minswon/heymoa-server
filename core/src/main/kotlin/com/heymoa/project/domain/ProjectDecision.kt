package com.heymoa.project.domain

import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import io.hypersistence.tsid.TSID
import java.time.Instant

class ProjectDecision private constructor(
    val id: String,
    val projectId: String,
    val fromMeeting: Boolean,
    val createdBy: String?,
    revision: Long,
    content: String,
    edited: Boolean,
    end: End?,
) {
    var revision: Long = revision
        private set

    var content: String = content
        private set

    var edited: Boolean = edited
        private set

    var end: End? = end
        private set

    fun revise(expectedRevision: Long, next: String): Boolean {
        requireOpen(expectedRevision)
        if (content == next) return false
        content = next
        revision++
        edited = true
        return true
    }

    fun end(expectedRevision: Long, end: End) {
        requireOpen(expectedRevision)
        this.end = end
    }

    fun endByApproval(at: Instant, approvalId: String) {
        if (end == null) end = End(at, approvalId = approvalId)
    }

    fun requireOpen(expectedRevision: Long) {
        if (end != null || revision != expectedRevision) throw ProjectKnowledgeConflictException()
    }

    data class End(
        val at: Instant,
        val userId: String? = null,
        val approvalId: String? = null,
        val reason: String? = null,
        val supersededBy: String? = null,
    )

    companion object {
        fun create(projectId: String, content: String, userId: String) =
            ProjectDecision(TSID.Factory.getTsid().toString(), projectId, false, userId, 1, content, false, null)

        fun ofMeeting(projectId: String, item: MeetingReviewItemRecord) = ProjectDecision(
            item.itemId,
            projectId,
            true,
            null,
            item.revision,
            item.content,
            false,
            item.endedAt?.let { End(it, approvalId = item.endedByApprovalId) },
        )

        fun restore(
            id: String,
            projectId: String,
            fromMeeting: Boolean,
            createdBy: String?,
            revision: Long,
            content: String,
            edited: Boolean,
            end: End?,
        ) = ProjectDecision(id, projectId, fromMeeting, createdBy, revision, content, edited, end)
    }
}
