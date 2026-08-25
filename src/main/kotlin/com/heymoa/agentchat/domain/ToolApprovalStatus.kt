package com.heymoa.agentchat.domain

/**
 * 승인 하나의 수명.
 *
 * **만료가 없다.** 승인은 사람이 답할 때까지 살고, 답 없는 대기를 끝내는 것은 「중지」 하나다 —
 * 상한을 두면 지난 카드가 「거절」로 기록되고 **사용자는 아무것도 안 눌렀는데 거절한 것으로
 * 남는다.** 좀비 카드는 시간이 아니라 `turn_id` 대조가 막는다 (APP-487).
 */
enum class ToolApprovalStatus {
    PENDING,

    /**
     * 승인 응답이 PENDING을 원자적으로 claim해 AI 재개 중계가 진행 중인 상태. 이 전이에 성공한 요청만
     * AI를 호출하므로 더블 클릭이 배제된다. 확정(APPROVED/REJECTED)은 여전히 스트림의
     * tool_approval_resolved가 한다.
     */
    RESOLVING,
    APPROVED,
    REJECTED,
}
