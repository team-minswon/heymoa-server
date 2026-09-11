package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 할 일 한 판의 스냅샷. 추가만 한다. [approvalId] 가 없으면 사람이 프로젝트에서 바꾼 판이다. */
@Entity
@Table(name = "project_task_revisions")
class ProjectTaskRevision private constructor(
    @Column(length = 13, nullable = false, updatable = false) val taskId: String,
    @Column(nullable = false, updatable = false) val revision: Long,
    @Column(length = 13, updatable = false) val approvalId: String?,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val content: String,
    @Enumerated(EnumType.STRING) @Column(length = 16, nullable = false, updatable = false)
    val taskStatus: KnowledgeTaskStatus,
    @Column(columnDefinition = "TEXT", updatable = false) val assigneeText: String?,
    @Column(columnDefinition = "TEXT", updatable = false) val dueText: String?,
    @Column(nullable = false, updatable = false) val ended: Boolean,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    companion object {
        fun capture(task: ProjectTask, approvalId: String?) = ProjectTaskRevision(
            requireNotNull(task.id),
            task.revision,
            approvalId,
            task.content,
            task.taskStatus,
            task.assigneeText,
            task.dueText,
            !task.current,
        )
    }
}
