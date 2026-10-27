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

/**
 * 외부 에이전트가 맡긴 사람의 이름으로 할 일을 만든다(APP-1461). 검사·저장·이력은 화면의 생성과 같은 [CreateProjectTaskHandler]
 * 를 지나고, 판 이력에 [ProjectTaskChangeSource.EXTERNAL_AGENT] 와 위임 id 가 남는다. 항목마다 따로 반영한다.
 */
@Service
class CreateAgentTasksService(private val writes: AgentTaskWriteHandler, private val tasks: CreateProjectTaskHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 할 일 변경을 허용하지 않은 위임은 도구가 부르기 전에 거절한다. 여기 닿으면 도구의 판정이 빠진 것이다. */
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
