package com.heymoa.project.domain

import com.heymoa.analysis.domain.Assignee
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDate

/**
 * 할 일 한 판의 스냅샷. 추가만 합니다. 판을 만든 출처는 확정 기록([approvalId])이나 바꾼 사람([changedBy]) 중
 * 하나이고, 저장 시각은 `createdAt` 입니다.
 */
@Entity
@Table(name = "project_task_revisions")
class ProjectTaskRevision private constructor(
    @Column(length = 13, nullable = false, updatable = false) val taskId: String,
    @Column(nullable = false, updatable = false) val revision: Long,
    @Column(length = 13, updatable = false) val approvalId: String?,
    @Column(length = 13, updatable = false) val changedBy: String?,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val content: String,
    @Enumerated(EnumType.STRING) @Column(length = 16, nullable = false, updatable = false)
    val taskStatus: KnowledgeTaskStatus,
    @Embedded val assignee: Assignee?,
    @Column(name = "due_date", updatable = false) val due: LocalDate?,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    companion object {
        /** 회의 확정이 만든 판. */
        fun byApproval(task: ProjectTask, approvalId: String) = capture(task, approvalId, null)

        /** 사람이 프로젝트에서 만들거나 바꾼 판. */
        fun byMember(task: ProjectTask, userId: String) = capture(task, null, userId)

        private fun capture(task: ProjectTask, approvalId: String?, changedBy: String?) = ProjectTaskRevision(
            requireNotNull(task.id),
            task.revision,
            approvalId,
            changedBy,
            task.content,
            task.taskStatus,
            task.assignee,
            task.due,
        )
    }
}
