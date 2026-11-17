package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.StreamFrame

/** Redis 예외는 그대로 올립니다. 부르는 쪽이 자기 실패 모드로 접습니다. */
interface AgentChatStreamReadPort {
    fun range(turnId: String, after: String?, count: Int = DEFAULT_COUNT): List<StreamFrame>

    fun readAll(turnId: String): List<StreamFrame>

    fun tail(turnId: String): StreamFrame?

    fun heartbeatToken(turnId: String): String?

    fun exists(turnId: String): Boolean

    companion object {
        const val DEFAULT_COUNT = 200
    }
}
