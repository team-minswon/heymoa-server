package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.StreamFrame

/** 턴 스트림을 읽는다. Redis 예외는 그대로 올린다. 구현은 infra/redis 의 `AgentChatStreamReader` 다. */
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
