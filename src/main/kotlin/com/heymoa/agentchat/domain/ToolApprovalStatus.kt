package com.heymoa.agentchat.domain

enum class ToolApprovalStatus {
    PENDING,

    /**
     * 승인 응답이 PENDING을 원자적으로 claim해 AI 재개 중계가 진행 중인 상태. 이 전이에 성공한 요청만
     * AI를 호출하므로 더블 클릭·중계 도중 만료가 배제된다. 확정(APPROVED/REJECTED)은 여전히 스트림의
     * tool_approval_resolved가 한다.
     */
    RESOLVING,
    APPROVED,
    REJECTED,
    EXPIRED,
}
