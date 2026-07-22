package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat

interface AgentChatRepository {
    fun save(chat: AgentChat): AgentChat

    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    fun findActiveByUserIdAndWorkspaceId(userId: String, workspaceId: String): AgentChat?

    fun findActiveByUserIdAndNoteId(userId: String, noteId: String): AgentChat?

    /** 대기 중인 변경을 즉시 DB에 반영한다. 활성 세션 전환 후 새 세션을 넣기 전에 순서를 강제할 때 쓴다. */
    fun flush()
}
