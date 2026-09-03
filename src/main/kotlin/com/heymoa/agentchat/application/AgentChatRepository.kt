package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import java.time.Instant

interface AgentChatRepository {
    fun save(chat: AgentChat): AgentChat

    fun findById(id: String): AgentChat?

    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    /**
     * 마지막 활동 시각을 민다. **목록 정렬이 참이 되는 자리다** — 메시지도 턴도 다른 표라 대화 행을
     * 건드리는 것이 이것뿐이다.
     */
    fun touch(chatId: String, now: Instant)
}
