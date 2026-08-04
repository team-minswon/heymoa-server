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
    role: WorkspaceMemberRole,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var role: WorkspaceMemberRole = role
        protected set

    /** 역할 변경의 유일한 입구. 마지막 ADMIN 판정은 행 사이의 조건이라 여기가 아니라 핸들러가 본다. */
    fun changeRole(role: WorkspaceMemberRole) {
        this.role = role
    }
}
