package com.heymoa.project.domain

import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import java.time.Instant

class MeetingApproval private constructor(
    val id: String,
    val projectId: String,
    val noteId: String?,
    val approvedBy: String,
    val requestBody: String,
    val approvalVersion: Long,
    val createdAt: Instant,
) {
    fun requireSameRequest(requestId: String, projectId: String, noteId: String, approvedBy: String, body: String) {
        if (id != requestId || this.projectId != projectId || this.noteId != noteId ||
            this.approvedBy != approvedBy || requestBody != body
        ) {
            throw ProjectKnowledgeConflictException()
        }
    }

    companion object {
        fun create(
            id: String,
            projectId: String,
            noteId: String,
            approvedBy: String,
            requestBody: String,
            approvalVersion: Long,
        ) = MeetingApproval(id, projectId, noteId, approvedBy, requestBody, approvalVersion, Instant.EPOCH)

        fun restore(
            id: String,
            projectId: String,
            noteId: String?,
            approvedBy: String,
            requestBody: String,
            approvalVersion: Long,
            createdAt: Instant,
        ) = MeetingApproval(id, projectId, noteId, approvedBy, requestBody, approvalVersion, createdAt)
    }
}
