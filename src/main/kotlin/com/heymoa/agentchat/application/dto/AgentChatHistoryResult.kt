package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatTurn

/**
 * 히스토리 한 벌. 메시지와 **턴 둘**을 함께 준다.
 *
 * [activeTurn]은 지금 도는 턴, [lastTurn]은 마지막 턴이다. 도는 턴이 있으면 둘이 **같은 행을**
 * 가리킨다 — 브라우저는 `turnId`로 겹쳐 읽는다. 둘을 갈라 주는 이유는 화면이 답해야 하는
 * 질문이 둘이기 때문이다: 「지금 돌고 있나」와 「앞 답이 어떻게 끝났나」.
 *
 * [cursor]는 히스토리를 읽고 스트림에 붙는 브라우저가 「여기까지는 이미 안다」로 쓰는 값이다.
 * **[activeTurn]이 있으면 그 턴의 시작 경계**이고, 없으면 굳은 마지막 번호다 — 도는 턴의 답은
 * [messages]에 아직 없어서, 굳은 마지막 번호를 주면 답의 앞부분이 재생에서 사라진다.
 *
 * **`null` 이 아니다.** 대화가 조용했으면 `0` 이고, 그것은 「처음부터 다시」가 아니라
 * **「받을 백로그가 없다」**는 뜻이다 — 번호가 1부터라 `after=0` 은 「전부 달라」이고 빈 로그에
 * 대해서는 아무것도 안 준다.
 */
data class AgentChatHistoryResult(
    val messages: List<AgentChatMessageResult>,
    val activeTurn: AgentChatTurn?,
    val lastTurn: AgentChatTurn?,
    val cursor: Long,
    /**
     * 돌아온 화면이 다시 그릴 승인 카드. **[activeTurn]이 `WAITING_APPROVAL` 일 때만 있다** —
     * 상태로 안 가르면 중지된 옛 턴의 카드가 새 턴 위에 「눌러도 404」로 뜬다.
     */
    val pendingApproval: PendingApproval?,
)
