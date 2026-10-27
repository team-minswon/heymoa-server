package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.agentdelegation.application.dto.AgentTaskUpdateItem
import com.heymoa.agentdelegation.application.dto.AgentTaskWriteResult
import com.heymoa.project.application.PatchProjectTaskHandler
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.domain.ProjectTaskChangeSource
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 외부 에이전트가 맡긴 사람의 이름으로 할 일을 고친다(APP-1461). 앱 안 에이전트와 달리 **읽은 판이 지금 판일 때만** 반영한다 —
 * 오래된 값으로 사람의 최신 수정을 덮지 않게. 판이 같으면 보낸 필드만 지금 값에 얹어 화면 수정과 같은 전체 값으로 반영하고,
 * 잠금·담당 검사·저장·이력은 [PatchProjectTaskHandler] 를 지난다. 항목마다 따로 반영한다.
 */
@Service
class UpdateAgentTasksService(private val writes: AgentTaskWriteHandler, private val tasks: PatchProjectTaskHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 할 일을 두 번 고치는 호출과 허용하지 않은 위임은 도구가 거절한다. 여기 닿으면 도구의 판정이 빠진 것이다. */
    operator fun invoke(
        delegation: ActiveAgentDelegation,
        items: List<AgentTaskUpdateItem>,
    ): List<AgentTaskWriteResult> {
        require(delegation.allowsTaskChanges)
        require(items.map { it.taskId }.distinct().size == items.size)
        val results = writes.each(items) { item ->
            if (item.content?.isBlank() == true) throw ProjectKnowledgeItemInvalidException()
            val (project, task) = tasks.lock(delegation.userId, delegation.workspaceId, item.projectId, item.taskId)
            tasks.revise(
                project,
                task,
                UpdateProjectTaskCommand(
                    delegation.userId,
                    delegation.workspaceId,
                    item.projectId,
                    item.taskId,
                    item.revision,
                    item.content ?: task.content,
                    item.status ?: task.taskStatus,
                    if (item.assigneeId != null) {
                        item.assigneeId.value?.let { writes.assignee(delegation.workspaceId, it) }
                    } else {
                        task.assignee
                    },
                    if (item.due != null) item.due.value else task.due,
                    ProjectTaskChangeSource.EXTERNAL_AGENT,
                    delegation.delegationId,
                ),
            )
        }
        log.info(
            "외부 에이전트 할 일 수정 완료: userId={}, delegationId={}, count={}, failedCount={}",
            delegation.userId,
            delegation.delegationId,
            items.size,
            results.count { it.failure != null },
        )
        return results
    }
}
