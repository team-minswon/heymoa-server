package com.heymoa.project.infra.persistence

import com.heymoa.analysis.infra.persistence.AssigneeEmbeddable
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.ProjectTask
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

/** 프로젝트 할 일의 JPA 매핑이다. 규칙은 도메인 모델 [ProjectTask] 가 갖고, 여기는 열과 id 부여만 안다. */
@Entity
@Table(name = "project_tasks")
class ProjectTaskEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(nullable = false)
    var revision: Long = 1
        protected set

    @Column(columnDefinition = "TEXT", nullable = false)
    var content: String = ""
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    var taskStatus: KnowledgeTaskStatus = KnowledgeTaskStatus.OPEN
        protected set

    @Embedded
    var assignee: AssigneeEmbeddable? = null
        protected set

    @Column(name = "due_date")
    var due: LocalDate? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값을 옮긴다. */
    fun reflect(task: ProjectTask) {
        revision = task.revision
        content = task.content
        taskStatus = task.taskStatus
        assignee = task.assignee?.let(AssigneeEmbeddable::from)
        due = task.due
    }

    fun toDomain(): ProjectTask = ProjectTask.restore(
        id = requireNotNull(id) { "저장되지 않은 할 일 엔티티는 도메인 모델로 옮길 수 없습니다" },
        projectId = projectId,
        revision = revision,
        values = ProjectTask.Values(content, taskStatus, assignee?.toDomain(), due),
    )

    companion object {
        fun from(task: ProjectTask): ProjectTaskEntity = ProjectTaskEntity(task.projectId).also { it.reflect(task) }
    }
}
