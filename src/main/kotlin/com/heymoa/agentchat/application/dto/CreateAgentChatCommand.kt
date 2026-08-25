package com.heymoa.agentchat.application.dto

/** **`workspaceId` 가 없다** — 경로가 말한다(`POST /v1/workspaces/{workspaceId}/agent-chats`). */
data class CreateAgentChatCommand(val title: String?)
