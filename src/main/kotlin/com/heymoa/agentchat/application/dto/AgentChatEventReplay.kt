package com.heymoa.agentchat.application.dto

/**
 * 로그가 재생으로 돌려주는 것. **목록과 바닥이 한 값인 것이 요점이다.**
 *
 * 갈라 읽으면 그 사이에 트리밍이 앞을 잘라 **「바닥은 옛것, 목록은 새것」**이 된다. 그러면
 * 호출부가 「메울 수 있다」로 판정하고 재생을 내보내는데 실제로는 구멍이 있고, **오류가 안
 * 난다** — 화면에 답의 앞부분이 비는 것으로만 드러난다.
 *
 * [floor]는 **버려진 마지막 번호**다. `after < floor` 이면 그 사이가 이미 없다는 뜻이라
 * 호출부가 재생 대신 히스토리 재조회로 보내야 한다. 아무것도 안 버렸으면 `0`이다.
 */
data class AgentChatEventReplay(val events: List<AgentChatEvent>, val floor: Long)
