package com.heymoa.workspace.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceStatus
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "workspaces")
class WorkspaceEntity private constructor() : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = Workspace.MAX_NAME_LENGTH, nullable = false)
    var name: String = ""
        protected set

    @Column(length = Workspace.MAX_DESCRIPTION_LENGTH)
    var description: String? = null
        protected set

    @Column(nullable = false)
    var agentAccessAllowed: Boolean = true
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 10, nullable = false)
    var status: WorkspaceStatus = WorkspaceStatus.ACTIVE
        protected set

    var deletingSince: Instant? = null
        protected set

    fun reflect(workspace: Workspace) {
        name = workspace.name
        description = workspace.description
        agentAccessAllowed = workspace.agentAccessAllowed
        status = workspace.status
        deletingSince = workspace.deletingSince
    }

    fun toDomain(): Workspace = Workspace.restore(
        id = requireNotNull(id) { "저장되지 않은 워크스페이스 엔티티는 도메인 모델로 옮길 수 없습니다" },
        name = name,
        description = description,
        agentAccessAllowed = agentAccessAllowed,
        createdAt = createdAt,
        updatedAt = updatedAt,
        status = status,
        deletingSince = deletingSince,
    )

    companion object {
        fun from(workspace: Workspace): WorkspaceEntity = WorkspaceEntity().also { it.reflect(workspace) }
    }
}
