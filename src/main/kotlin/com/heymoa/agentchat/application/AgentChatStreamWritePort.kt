package com.heymoa.agentchat.application

/** server 가 턴 스트림에 쓰는 것(종료 프레임·취소 표식). 구현은 infra/redis 의 `AgentChatStreamWriter` 다. */
interface AgentChatStreamWritePort {
    fun append(turnId: String, name: String, data: String): String

    fun markCancelled(turnId: String)
}
