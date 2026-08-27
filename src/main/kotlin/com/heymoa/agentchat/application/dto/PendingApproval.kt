package com.heymoa.agentchat.application.dto

/**
 * 돌아온 화면이 카드를 다시 그리는 값. **`WAITING_APPROVAL` 일 때만 싣는다** — 상태로 안 가르면
 * 중지된 옛 턴의 `PENDING` 행이 새 턴 위에 **「눌러도 404 인 카드」**로 뜬다. 만료를 안 두므로
 * 그 행이 저절로 사라지지 않는다.
 *
 * [args]가 여기 있는 이유가 **재진입**이다. 라이브 화면은 그 값을 `tool_call_start` 에서 받지만,
 * 카드를 띄운 채 나갔다 돌아오면 그 프레임은 이미 버퍼에서 밀려났다.
 *
 * **`expiresAt` 이 없다.** 만료를 안 두므로 「이 시각을 넘기면 눌러도 404」가 거짓이 된다 —
 * 필드를 남기면 화면이 **없는 시계**를 그린다. 답 없는 대기를 끝내는 것은 「중지」다.
 */
data class PendingApproval(val approvalId: String, val tool: String, val summary: String?, val args: String?)
