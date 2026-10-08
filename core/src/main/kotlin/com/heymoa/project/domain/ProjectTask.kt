package com.heymoa.project.domain

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

/**
 * 프로젝트의 할 일. 지식 노드와 달리 바뀌고, 바뀔 때마다 판이 오르며 [ProjectTaskRevision] 이 남는다.
 * 현재성을 끝내지 않고 상태(완료·취소)로 마친다.
 *
 * JPA 를 모르는 도메인 모델이다. 매핑은 영속 모듈의 `ProjectTaskEntity` 가 하고, [id] 는 저장 전에는 null 이다.
 * [revise] 한 서비스가 `save` 를 명시한다.
 */
class ProjectTask private constructor(val id: String?, val projectId: String, revision: Long, values: Values) {
    var revision: Long = revision
        private set

    var content: String = values.content
        private set

    var taskStatus: KnowledgeTaskStatus = values.taskStatus
        private set

    var assignee: Assignee? = values.assignee
        private set

    var due: LocalDate? = values.due
        private set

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
        ) = ProjectTask(null, projectId, 1, Values(content, taskStatus, assignee, due))

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(id: String, projectId: String, revision: Long, values: Values) =
            ProjectTask(id, projectId, revision, values)
    }
}
