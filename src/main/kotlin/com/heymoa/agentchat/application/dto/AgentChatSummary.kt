package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/**
 * 목록 한 줄.
 *
 * [runningTurn]은 **`activeTurn` 이 아니다** — 이름도 모양도 다르게 둔다. `{turnId, status}`
 * 둘뿐이고,
 *
 * - **본문을 안 싣는다.** 목록은 폴링으로 돌고 50개분 본문이 주기마다 흐를 이유가 없다
 * - **대기 중인 승인도 안 싣는다.** 배지에 필요한 것은 「승인을 기다린다」까지다
 * - **턴 id 는 싣는다.** 폴링이 「같은 턴이 아직 돈다」와 「새 턴이 시작됐다」를 가른다
 *
 * 뜻이 겹친다고 합치면 **같은 이름이 두 모양**이 되고, 목록이 본문 50벌을 안 나른다는 판단이
 * 이름에서 안 보이게 된다.
 *
 * [title]은 **절대 비지 않는다** — 빈 값이면 `"새 대화"` 다.
 */
data class AgentChatSummary(
    val chatId: String,
    val title: String,
    val updatedAt: Instant,
    val runningTurn: RunningTurn?,
)

/**
 * 목록 조회가 대화 행에서 뽑는 것. **`@QueryProjection` 을 쓰는 이유**는 raw `Tuple` 이면
 * select 목록과 꺼내는 자리가 따로 바뀔 수 있어서다 — 필드를 빼먹어도 컴파일이 되고
 * 런타임에야 터진다.
 */
data class AgentChatRow @QueryProjection constructor(val chatId: String, val title: String, val updatedAt: Instant)

/** 살아 있는 턴 한 줄. 같은 이유로 Q DTO 다. */
data class RunningTurnRow @QueryProjection constructor(
    val chatId: String,
    val turnId: String,
    val status: AgentChatTurnStatus,
)

/**
 * 목록의 배지가 읽는 값.
 *
 * ⚠️ **여기서 `WAITING_APPROVAL` 은 「도는 턴」에 든다.** 이 자리의 질문이 **「배지를 붙일까」**
 * 라서다 — 사람을 기다리는 대화도 목록에서 「아직 안 끝났다」로 보여야 한다.
 *
 * **구독을 열어 둘까는 다른 질문이고 답이 반대다**(APP-486). 같은 낱말이지만 재는 것이 다르다.
 *
 * 집합은 [AgentChatTurnStatus.LIVE] 하나를 쓴다 — `uq_agent_chat_turns_live` 의 조건과
 * **같아야** 목록의 배지가 끝난 턴을 도는 것으로 그리거나 도는 턴을 놓치지 않는다.
 */
data class RunningTurn(val turnId: String, val status: AgentChatTurnStatus)
