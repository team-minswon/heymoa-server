package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "meeting_approvals")
class MeetingApproval private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val approvedBy: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val requestBody: String,
    @Column(nullable = false, updatable = false) val approvalVersion: Long,
) : AuditableEntity() {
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
        ) = MeetingApproval(id, projectId, noteId, approvedBy, requestBody, approvalVersion)
    }
}
