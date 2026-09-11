package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 프로젝트의 할 일. 지식 노드와 달리 바뀌고, 바뀔 때마다 판이 오르며 [ProjectTaskRevision] 이 남는다. */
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

    @Column(columnDefinition = "TEXT")
    var assigneeText: String? = values.assigneeText
        protected set

    @Column(columnDefinition = "TEXT")
    var dueText: String? = values.dueText
        protected set

    var endedAt: Instant? = null
        protected set

    @Column(length = 13)
    var endedByApprovalId: String? = null
        protected set

    val current: Boolean
        get() = endedAt == null

    init {
        require(values.current) { "할 일은 현재 상태로 만듭니다." }
    }

    fun values() = Values(content, current, taskStatus, assigneeText, dueText)

    /**
     * 기대 판이 맞으면 [next] 로 바꾸고 판을 올린다. 값이 같으면 판을 올리지 않는다.
     * `next.current = false` 는 이 할 일의 현재성을 끝낸다. 끝난 할 일은 되살리지 않는다.
     */
    fun revise(expectedRevision: Long, next: Values, at: Instant, approvalId: String?): Boolean {
        if (revision != expectedRevision || endedAt != null || (!next.current && approvalId == null)) {
            throw ProjectKnowledgeConflictException()
        }
        if (values() == next) return false
        content = next.content
        taskStatus = next.taskStatus
        assigneeText = next.assigneeText
        dueText = next.dueText
        if (!next.current) {
            endedAt = at
            endedByApprovalId = approvalId
        }
        revision++
        return true
    }

    data class Values(
        val content: String,
        val current: Boolean,
        val taskStatus: KnowledgeTaskStatus,
        val assigneeText: String?,
        val dueText: String?,
    ) {
        init {
            require(content.isNotEmpty()) { "할 일 내용은 비어 있을 수 없습니다." }
            require(assigneeText?.isBlank() != true && dueText?.isBlank() != true) { "담당·기한 원문은 공백일 수 없습니다." }
        }
    }

    companion object {
        fun create(
            projectId: String,
            content: String,
            taskStatus: KnowledgeTaskStatus = KnowledgeTaskStatus.OPEN,
            assigneeText: String? = null,
            dueText: String? = null,
        ) = ProjectTask(projectId, Values(content, true, taskStatus, assigneeText, dueText))
    }
}
