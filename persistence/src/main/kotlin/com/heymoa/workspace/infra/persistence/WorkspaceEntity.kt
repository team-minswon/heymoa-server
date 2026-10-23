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

/** 워크스페이스의 JPA 매핑이다. 규칙은 도메인 모델 [Workspace] 가 갖고, 여기는 열과 id 부여만 안다. */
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

    /**
     * 도메인 모델에서 바뀔 수 있는 값만 옮긴다. 허용 여부도 옮기므로, 이 행을 바꾸는 쪽은 잠그고 읽은 모델을 저장해야 한다 —
     * 잠그지 않고 읽은 모델을 저장하면 그사이 커밋된 외부 에이전트 끄기를 덮어 다시 켠다(APP-939).
     */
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
