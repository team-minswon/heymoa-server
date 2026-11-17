package com.heymoa.agentchat.domain

enum class AgentChatTurnStatus {
    IN_PROGRESS,

    WAITING_APPROVAL,
    COMPLETED,
    FAILED,
    CANCELLED,
    ;

    val terminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    companion object {
        val LIVE: List<AgentChatTurnStatus> = entries.filterNot { it.terminal }
    }
}
