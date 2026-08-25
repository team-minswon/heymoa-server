package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatTurn

/**
 * 히스토리 한 벌. 메시지와 **턴 둘**을 함께 준다.
 *
 * [activeTurn]은 지금 도는 턴, [lastTurn]은 마지막 턴이다. 도는 턴이 있으면 둘이 **같은 행을**
 * 가리킨다 — 브라우저는 `turnId`로 겹쳐 읽는다. 둘을 갈라 주는 이유는 화면이 답해야 하는
 * 질문이 둘이기 때문이다: 「지금 돌고 있나」와 「앞 답이 어떻게 끝났나」.
 */
data class AgentChatHistoryResult(
    val messages: List<AgentChatMessageResult>,
    val activeTurn: AgentChatTurn?,
    val lastTurn: AgentChatTurn?,
)
