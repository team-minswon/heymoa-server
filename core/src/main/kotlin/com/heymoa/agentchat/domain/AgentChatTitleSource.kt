package com.heymoa.agentchat.domain

enum class AgentChatTitleSource {
    DEFAULT,

    QUESTION,

    AI,

    USER,
    ;

    companion object {
        val REPLACEABLE: List<AgentChatTitleSource> = listOf(DEFAULT, QUESTION)
    }
}
