package com.heymoa.agentchat.infra.ai.dto

/**
 * 재개 요청. **메시지 요청이 받는 것을 전부 다시 받는다** — ai 가 1차에서 붙들어 둔 것이
 * 하나도 없으므로 범위도 크리덴셜도 이 요청이 다시 실어 와야 한다 (APP-482).
 *
 * **질문과 범위는 브라우저가 보낸 값이 아니다.** server 가 **그 턴의 `USER` 행에서 다시 읽어**
 * 채운다 — 믿으면 승인 한 번으로 다른 질문·다른 범위를 실행시킬 수 있다.
 */
data class ResumeApprovalApiRequest(
    val decision: String,
    val message: String,
    val workspaceId: String,
    val noteIds: List<String>,
    val projectIds: List<String>,
    val requestedBy: String,
    /** 표시 이름이 아니라 멤버 확인용 식별자다. 메시지 요청과 같은 뜻이다. */
    val requestedByUserId: String,
    /** 재개도 같은 턴이다. **1차 스트림과 같은 값**이 실려야 로그가 한 줄로 이어진다. */
    val turnId: String,
    val toolCredentials: Map<String, String>,
)
