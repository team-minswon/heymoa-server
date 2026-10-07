package com.heymoa.project.domain

import com.heymoa.analysis.domain.Assignee
import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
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

/**
 * 프로젝트의 할 일. 지식 노드와 달리 바뀌고, 바뀔 때마다 판이 오르며 [ProjectTaskRevision] 이 남는다.
 * 현재성을 끝내지 않고 상태(완료·취소)로 마친다.
 */
@Entity
@Table(name = "project_tasks")
class ProjectTask private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    values: Values,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(nullable = false)
    var revision: Long = 1
        protected set

    @Column(columnDefinition = "TEXT", nullable = false)
    var content: String = values.content
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    var taskStatus: KnowledgeTaskStatus = values.taskStatus
        protected set

    @Embedded
    var assignee: Assignee? = values.assignee
        protected set

    @Column(name = "due_date")
    var due: LocalDate? = values.due
        protected set

    fun values() = Values(content, taskStatus, assignee, due)

    /** 기대 판이 맞으면 [next] 로 바꾸고 판을 올린다. 값이 같으면 판을 올리지 않는다. */
    fun revise(expectedRevision: Long, next: Values): Boolean {
        if (revision != expectedRevision) throw ProjectKnowledgeConflictException()
        if (values() == next) return false
        content = next.content
        taskStatus = next.taskStatus
        assignee = next.assignee
        due = next.due
        revision++
        return true
    }

    data class Values(
        val content: String,
        val taskStatus: KnowledgeTaskStatus,
        val assignee: Assignee?,
        val due: LocalDate?,
    ) {
        init {
            require(content.isNotEmpty()) { "할 일 내용은 비어 있을 수 없습니다." }
        }
    }

    companion object {
        fun create(
            projectId: String,
            content: String,
            taskStatus: KnowledgeTaskStatus = KnowledgeTaskStatus.OPEN,
            assignee: Assignee? = null,
            due: LocalDate? = null,
        ) = ProjectTask(projectId, Values(content, taskStatus, assignee, due))
    }
}
