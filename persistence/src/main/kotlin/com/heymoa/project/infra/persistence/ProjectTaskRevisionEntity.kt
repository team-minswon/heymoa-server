package com.heymoa.project.infra.persistence

import com.heymoa.analysis.infra.persistence.AssigneeEmbeddable
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.shared.domain.KnowledgeTaskStatus
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDate

/** 할 일 한 판의 스냅샷의 JPA 매핑이다. 추가만 하므로 `reflect` 가 없다. 도메인 모델은 [ProjectTaskRevision] 이다. */
@Entity
@Table(name = "project_task_revisions")
class ProjectTaskRevisionEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val taskId: String,
    @Column(nullable = false, updatable = false) val revision: Long,
    @Column(length = 13, updatable = false) val approvalId: String?,
    @Column(length = 13, updatable = false) val changedBy: String?,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val content: String,
    @Enumerated(EnumType.STRING) @Column(length = 16, nullable = false, updatable = false)
    val taskStatus: KnowledgeTaskStatus,
    @Embedded val assignee: AssigneeEmbeddable?,
    @Column(name = "due_date", updatable = false) val due: LocalDate?,
    @Column(updatable = false) val approvalVersion: Long?,
    @Enumerated(EnumType.STRING) @Column(name = "change_source", length = 16, updatable = false)
    val changeSource: ProjectTaskChangeSource?,
    @Column(length = 13, updatable = false) val delegationId: String?,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    fun toDomain(): ProjectTaskRevision = ProjectTaskRevision.restore(
        id = requireNotNull(id) { "저장되지 않은 할 일 판 엔티티는 도메인 모델로 옮길 수 없습니다" },
        taskId = taskId,
        revision = revision,
        approvalId = approvalId,
        changedBy = changedBy,
        content = content,
        taskStatus = taskStatus,
        assignee = assignee?.toDomain(),
        due = due,
        approvalVersion = approvalVersion,
        changeSource = changeSource,
        delegationId = delegationId,
        createdAt = createdAt,
    )

    companion object {
        fun from(revision: ProjectTaskRevision): ProjectTaskRevisionEntity = ProjectTaskRevisionEntity(
            revision.taskId,
            revision.revision,
            revision.approvalId,
            revision.changedBy,
            revision.content,
            revision.taskStatus,
            revision.assignee?.let(AssigneeEmbeddable::from),
            revision.due,
            revision.approvalVersion,
            revision.storedChangeSource,
            revision.delegationId,
        )
    }
}
