package com.heymoa.workspace.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.shared.domain.TermText
import com.heymoa.workspace.domain.WorkspaceTerm
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 워크스페이스 용어의 JPA 매핑이다. 한 번 넣으면 바뀌지 않아 `reflect` 가 없다. */
@Entity
@Table(name = "workspace_terms")
class WorkspaceTermEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    @Column(length = TermText.MAX_LENGTH, nullable = false, updatable = false)
    val term: String,
    @Column(length = TermText.MAX_KEY_LENGTH, nullable = false, updatable = false)
    val normalizedTerm: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    fun toDomain(): WorkspaceTerm = WorkspaceTerm.restore(
        id = requireNotNull(id) { "저장되지 않은 용어 엔티티는 도메인 모델로 옮길 수 없습니다" },
        workspaceId = workspaceId,
        term = term,
        createdAt = createdAt,
    )

    companion object {
        fun from(term: WorkspaceTerm): WorkspaceTermEntity = WorkspaceTermEntity(term.workspaceId, term.term, term.key)
    }
}
