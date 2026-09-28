package com.heymoa.agentchat.domain

/** 승인 하나의 수명. 만료 상태는 없다 — 이유는 [com.heymoa.agentchat.application.ToolApprovalRepository.claimForResolution]. */
enum class ToolApprovalStatus {
    PENDING,

    /**
     * 승인 응답이 PENDING을 원자적으로 claim해 ai 재개가 진행 중인 상태. 이 전이에 성공한 요청만
     * ai 를 호출하므로 더블 클릭이 배제된다. 확정(APPROVED/REJECTED)은 스트림의
     * tool_approval_resolved 가 한다.
     */
    RESOLVING,
    APPROVED,
    REJECTED,
}
