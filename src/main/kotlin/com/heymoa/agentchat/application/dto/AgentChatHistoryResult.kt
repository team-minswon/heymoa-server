package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatTurn

/**
 * 히스토리 한 벌. 메시지와 **턴 둘**을 함께 준다.
 *
 * [activeTurn]은 지금 도는 턴, [lastTurn]은 마지막 턴이다. 도는 턴이 있으면 둘이 **같은 행을**
 * 가리킨다 — 브라우저는 `turnId`로 겹쳐 읽는다. 둘을 갈라 주는 이유는 화면이 답해야 하는
 * 질문이 둘이기 때문이다: 「지금 돌고 있나」와 「앞 답이 어떻게 끝났나」.
 *
 * [cursor]는 도는 턴의 스트림에 붙을 때 `after` 로 넣는 재생 시작점이고, **[messages] 가 어디까지
 * 실렸는지와 한 몸이다.** 도는 턴이 있으면 안 굳은 구간을 여기서 행으로 만들어 실었으므로 커서는
 * 그 구간의 **마지막 프레임**이다 — 스트림은 그 뒤 새 것만 준다.
 *
 * `WAITING_APPROVAL` 만 예외다: 카드까지의 행을 정산이 이미 넣었고 카드 뒤에는 아무것도 없으므로
 * 재구성하지 않고 커서가 그 카드다. 도는 턴이 없거나 Redis 가 던지면 `null` 이라 처음부터 재생한다.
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
