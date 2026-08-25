package com.heymoa.agentchat.infra.ai.dto

/**
 * 재개 요청. **`decision` 한 필드뿐이다** — 질문도 범위도 안 싣는다.
 *
 * 그 둘은 server 가 **그 턴의 `USER` 행에서 다시 읽어** 도구 크리덴셜과 함께 넘긴다.
 * 브라우저가 보낸 값을 믿으면 승인 한 번으로 다른 질문·다른 범위를 실행시킬 수 있다.
 */
data class ResumeApprovalApiRequest(val decision: String, val toolCredentials: Map<String, String>)
