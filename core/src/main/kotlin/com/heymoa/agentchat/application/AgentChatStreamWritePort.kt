package com.heymoa.agentchat.application

interface AgentChatStreamWritePort {
    fun append(turnId: String, name: String, data: String): String

    fun markCancelled(turnId: String)
}
