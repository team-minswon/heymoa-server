package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.agentdelegation.application.dto.AgentTaskCreateItem
import com.heymoa.agentdelegation.application.dto.AgentTaskWriteResult
import com.heymoa.project.application.CreateProjectTaskHandler
import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.domain.ProjectTaskChangeSource
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class CreateAgentTasksService(private val writes: AgentTaskWriteHandler, private val tasks: CreateProjectTaskHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(
        delegation: ActiveAgentDelegation,
        items: List<AgentTaskCreateItem>,
    ): List<AgentTaskWriteResult> {
        require(delegation.allowsTaskChanges)
        val results = writes.each(items) { item ->
            if (item.content.isBlank()) throw ProjectKnowledgeItemInvalidException()
            tasks.create(
                CreateProjectTaskCommand(
                    delegation.userId,
                    delegation.workspaceId,
                    item.projectId,
                    item.content,
                    item.assigneeId?.let { writes.assignee(delegation.workspaceId, it) },
                    item.due,
                    ProjectTaskChangeSource.EXTERNAL_AGENT,
                    delegation.delegationId,
                ),
            )
        }
        log.info(
            "외부 에이전트 할 일 생성 완료: userId={}, delegationId={}, count={}, failedCount={}",
            delegation.userId,
            delegation.delegationId,
            items.size,
            results.count { it.failure != null },
        )
        return results
    }
}
