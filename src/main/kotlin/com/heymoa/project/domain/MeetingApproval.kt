package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

@Entity
@Table(name = "meeting_approvals")
class MeetingApproval private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val approvedBy: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val requestBody: String,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false) val result: MeetingApprovalResult,
) : AuditableEntity() {
    fun replay(
        requestId: String,
        projectId: String,
        noteId: String,
        approvedBy: String,
        body: String,
    ): MeetingApprovalResult {
        if (id != requestId || this.projectId != projectId || this.noteId != noteId ||
            this.approvedBy != approvedBy || requestBody != body
        ) {
            throw ProjectKnowledgeConflictException()
        }
        return result
    }

    companion object {
        fun create(
            id: String,
            projectId: String,
            noteId: String,
            approvedBy: String,
            requestBody: String,
            result: MeetingApprovalResult,
        ) = MeetingApproval(id, projectId, noteId, approvedBy, requestBody, result)
    }
}
