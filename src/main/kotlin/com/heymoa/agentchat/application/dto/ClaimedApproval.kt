package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ScopeRef

/**
 * 승인 게이트를 통과하고 claim 된 것. **질문과 범위가 여기 실려 있는 것이 요점이다** —
 * 승인 응답 본문은 `decision` 한 필드뿐이고, 그 둘은 **그 턴의 `USER` 행에서 다시 읽는다.**
 *
 * 브라우저가 보낸 값을 믿으면 **승인 한 번으로 다른 질문·다른 범위를 실행시킬 수 있다.**
 */
data class ClaimedApproval(val turnId: String, val message: String, val scope: List<ScopeRef>)
