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

@Service
class UpdateAgentTasksService(private val writes: AgentTaskWriteHandler, private val tasks: PatchProjectTaskHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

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
