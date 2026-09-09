package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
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
    @ElementCollection
    @CollectionTable(name = "meeting_approval_items", joinColumns = [JoinColumn(name = "approval_id")])
    protected val approved: MutableSet<MeetingApprovedItem> = mutableSetOf()

    val items: List<MeetingApprovedItem>
        get() = approved.sortedBy { it.review.itemId }

    fun record(items: List<MeetingApprovedItem>) {
        check(approved.isEmpty()) { "승인 대응은 한 번만 적습니다." }
        approved.addAll(items)
    }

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
