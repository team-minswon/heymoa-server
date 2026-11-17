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
