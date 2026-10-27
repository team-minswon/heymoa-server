package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentTaskWriteFailure
import com.heymoa.agentdelegation.application.dto.AgentTaskWriteResult
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.BaseException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate

/**
 * 외부 에이전트의 할 일 만들기·고치기가 함께 쓰는 자리(APP-1461). 항목마다 트랜잭션 하나로 반영하고, 항목의 실패를 거절 사유로
 * 옮겨 나머지 항목은 계속한다. 여기 없는 예외는 그대로 던진다 — 앞 항목은 이미 커밋됐고, 조용히 삼키면 빠진 분기를 아무도
 * 모른다.
 */
@Component
class AgentTaskWriteHandler(
    private val transactionTemplate: TransactionTemplate,
    private val assignees: AssigneeHandler,
) {
    fun <T> each(items: List<T>, write: (T) -> ProjectTaskResult): List<AgentTaskWriteResult> =
        items.mapIndexed { index, item ->
            try {
                val result = checkNotNull(transactionTemplate.execute { write(item) })
                AgentTaskWriteResult(index, result.taskId, result.revision, null)
            } catch (e: BaseException) {
                AgentTaskWriteResult(index, null, null, failureOf(e) ?: throw e)
            }
        }

    /**
     * 에이전트는 담당을 id 하나로 준다. 계정과 임시 참여자는 id 공간이 달라 그 워크스페이스의 멤버면 계정, 아니면 임시 참여자로
     * 본다. 임시 참여자도 아니면 만들기·고치기의 담당 검사가 거절한다.
     */
    fun assignee(workspaceId: String, id: String): Assignee =
        Assignee.user(id).takeIf { assignees.assignable(workspaceId, null, it) } ?: Assignee.guest(id)

    private fun failureOf(e: BaseException): AgentTaskWriteFailure? = when (e) {
        is ProjectKnowledgeConflictException -> AgentTaskWriteFailure.CONFLICT

        is ProjectNotFoundException,
        is ProjectKnowledgeItemNotFoundException,
        is WorkspaceNotFoundException,
        -> AgentTaskWriteFailure.NOT_FOUND

        is ProjectKnowledgeItemInvalidException -> AgentTaskWriteFailure.INVALID

        else -> null
    }
}
