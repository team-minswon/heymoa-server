package com.heymoa.workspace.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "workspace_members")
class WorkspaceMember(
    @Column(length = 13, nullable = false)
    val workspaceId: String,
    @Column(length = 13, nullable = false)
    val userId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val role: WorkspaceMemberRole,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null
}
