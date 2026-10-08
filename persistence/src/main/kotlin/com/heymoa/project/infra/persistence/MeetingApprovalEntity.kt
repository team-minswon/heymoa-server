package com.heymoa.project.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.MeetingApproval
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 회의 확정 기록의 JPA 매핑이다. 한 번 넣으면 바뀌지 않아 `reflect` 가 없다. 도메인 모델은 [MeetingApproval] 이다. */
@Entity
@Table(name = "meeting_approvals")
class MeetingApprovalEntity private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val approvedBy: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val requestBody: String,
    @Column(nullable = false, updatable = false) val approvalVersion: Long,
) : AuditableJpaEntity() {
    fun toDomain(): MeetingApproval =
        MeetingApproval.restore(id, projectId, noteId, approvedBy, requestBody, approvalVersion, createdAt)

    companion object {
        fun from(approval: MeetingApproval): MeetingApprovalEntity = MeetingApprovalEntity(
            approval.id,
            approval.projectId,
            approval.noteId,
            approval.approvedBy,
            approval.requestBody,
            approval.approvalVersion,
        )
    }
}
