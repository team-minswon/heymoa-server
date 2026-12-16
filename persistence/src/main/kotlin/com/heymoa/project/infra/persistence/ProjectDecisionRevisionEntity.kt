package com.heymoa.project.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "project_decision_revisions")
class ProjectDecisionRevisionEntity(
    @Column(length = 13, nullable = false, updatable = false) val decisionId: String,
    @Column(nullable = false, updatable = false) val revision: Long,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val content: String,
    @Column(length = 13, updatable = false) val changedBy: String?,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null
}
