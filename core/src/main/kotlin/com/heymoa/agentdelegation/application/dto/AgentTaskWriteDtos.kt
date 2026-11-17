package com.heymoa.agentdelegation.application.dto

import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

data class AgentTaskCreateItem(
    val projectId: String,
    val content: String,
    val assigneeId: String?,
    val due: LocalDate?,
)

data class AgentTaskUpdateItem(
    val projectId: String,
    val taskId: String,
    val revision: Long,
    val content: String?,
    val status: KnowledgeTaskStatus?,
    val assigneeId: AgentTaskChange<String?>?,
    val due: AgentTaskChange<LocalDate?>?,
)

data class AgentTaskChange<T>(val value: T)

data class AgentTaskWriteResult(
    val index: Int,
    val taskId: String?,
    val revision: Long?,
    val failure: AgentTaskWriteFailure?,
)

enum class AgentTaskWriteFailure {
    CONFLICT,

    NOT_FOUND,

    INVALID,
}
