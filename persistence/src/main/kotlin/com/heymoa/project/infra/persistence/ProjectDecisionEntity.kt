package com.heymoa.project.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.ProjectDecision
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "project_decisions")
class ProjectDecisionEntity private constructor(
    @Id @Column(length = 13) val id: String,
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Column(nullable = false, updatable = false) val fromMeeting: Boolean,
    @Column(length = 13, updatable = false) val createdBy: String?,
) : AuditableJpaEntity() {
    @Column(nullable = false)
    var revision: Long = 1
        protected set

    @Column(columnDefinition = "TEXT", nullable = false)
    var content: String = ""
        protected set

    @Column(nullable = false)
    var edited: Boolean = false
        protected set

    @Column(nullable = false)
    var approvalVersion: Long = 0
        protected set

    var endedAt: Instant? = null
        protected set

    @Column(length = 13)
    var endedBy: String? = null
        protected set

    @Column(length = 13)
    var endedByApprovalId: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var endReason: String? = null
        protected set

    @Column(length = 13)
    var supersededBy: String? = null
        protected set

    fun reflect(decision: ProjectDecision, approvalVersion: Long) {
        revision = decision.revision
        content = decision.content
        edited = decision.edited
        this.approvalVersion = approvalVersion
        endedAt = decision.end?.at
        endedBy = decision.end?.userId
        endedByApprovalId = decision.end?.approvalId
        endReason = decision.end?.reason
        supersededBy = decision.end?.supersededBy
    }

    fun toDomain(): ProjectDecision = ProjectDecision.restore(
        id,
        projectId,
        fromMeeting,
        createdBy,
        revision,
        content,
        edited,
        endedAt?.let { ProjectDecision.End(it, endedBy, endedByApprovalId, endReason, supersededBy) },
    )

    companion object {
        fun from(decision: ProjectDecision): ProjectDecisionEntity =
            ProjectDecisionEntity(decision.id, decision.projectId, decision.fromMeeting, decision.createdBy)
    }
}
