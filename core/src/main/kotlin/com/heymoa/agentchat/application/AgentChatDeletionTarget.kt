package com.heymoa.agentchat.application

sealed interface AgentChatDeletionTarget {
    data class One(val chatId: String, val userId: String) : AgentChatDeletionTarget

    data class OnlyAboutNote(val noteId: String, val projectId: String) : AgentChatDeletionTarget

    data class OnlyAboutProject(val projectId: String, val workspaceId: String) : AgentChatDeletionTarget

    data class OwnedIn(val userId: String, val workspaceId: String) : AgentChatDeletionTarget

    data class AllIn(val workspaceId: String) : AgentChatDeletionTarget

    data class AllOf(val userId: String) : AgentChatDeletionTarget
}
