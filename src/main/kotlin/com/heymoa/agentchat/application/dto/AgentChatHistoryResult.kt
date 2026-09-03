package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatTurn

/**
 * 히스토리 한 벌. 메시지와 **턴 둘**을 함께 준다.
 *
 * [activeTurn]은 지금 도는 턴, [lastTurn]은 마지막 턴이다. 도는 턴이 있으면 둘이 **같은 행을**
 * 가리킨다 — 브라우저는 `turnId`로 겹쳐 읽는다. 둘을 갈라 주는 이유는 화면이 답해야 하는
 * 질문이 둘이기 때문이다: 「지금 돌고 있나」와 「앞 답이 어떻게 끝났나」.
 *
 * [cursor]는 도는 턴의 스트림에 붙을 때 `after` 로 넣는 재생 시작점이다. **DB 행과 안 겹치는 자리다** —
 * 도는 턴에 승인 카드가 있었으면 마지막 카드의 entry id(카드까지의 행은 정산이 이미 넣었다), 그 밖에는
 * `null` 이라 처음부터 재생한다. 도는 턴이 없어도 `null` 이다.
 */
data class AgentChatHistoryResult(
    val messages: List<AgentChatMessageResult>,
    val activeTurn: AgentChatTurn?,
    val lastTurn: AgentChatTurn?,
    val cursor: String?,
    /**
     * 돌아온 화면이 다시 그릴 승인 카드. **[activeTurn]이 `WAITING_APPROVAL` 일 때만 있다** —
     * 상태로 안 가르면 중지된 옛 턴의 카드가 새 턴 위에 「눌러도 404」로 뜬다.
     */
    val pendingApproval: PendingApproval?,
)
