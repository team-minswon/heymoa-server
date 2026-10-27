package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.domain.ProjectTask
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.Instant
import java.time.LocalDate

data class ProjectTaskResult(
    val taskId: String,
    /**
     * 워크스페이스 단위로 받으면 할 일마다 프로젝트가 다르다. 전에는 web 이 `useQueries`
     * 결과 배열의 **인덱스로** 프로젝트를 대조해 이름을 붙였다 — 요청 하나가 실패해 배열이
     * 밀리면 남의 프로젝트 이름이 붙는다.
     */
    val projectId: String,
    val projectName: String,
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: ResolvedAssignee?,
    val due: LocalDate?,
    /** 지금 판을 외부 에이전트가 썼으면 그 표시. 사람이 이어서 고치면 null 이 된다(APP-1464). */
    val externalAgentChange: ExternalAgentChange? = null,
) {
    companion object {
        fun from(
            task: ProjectTask,
            projectName: String,
            assignees: Map<Assignee, ResolvedAssignee>,
            externalAgentChange: ExternalAgentChange? = null,
        ) = ProjectTaskResult(
            requireNotNull(task.id),
            task.projectId,
            projectName,
            task.revision,
            task.content,
            task.taskStatus,
            task.assignee?.let(assignees::get),
            task.due,
            externalAgentChange,
        )
    }
}

/** 지금 판을 쓴 외부 에이전트 연결의 이름과 그 판의 시각. 연결 행이 없으면 [connectionName] 은 null 이다. */
data class ExternalAgentChange(val connectionName: String?, val changedAt: Instant)
