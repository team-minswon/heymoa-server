package com.heymoa.agentdelegation.presentation.mcp

/**
 * 요청 하나 동안 도구가 채우고 인증 필터가 끝에 읽는 상자. 사용 내역에 남길 것만 담는다 — 인자와 결과 본문은
 * 여기 오지 않는다.
 *
 * SDK 서블릿이 처리를 끝까지 기다렸다 응답하므로(`Mono.block`) 필터가 체인에서 돌아왔을 때 이미 채워져 있다.
 */
class McpRequestUsage {
    var toolName: String? = null
    var resultCount: Int? = null
    var toolFailed: Boolean = false

    companion object {
        /** 요청 속성 이름. 필터가 넣고 [McpServerConfig] 의 맥락 추출기가 도구에 넘긴다. */
        const val ATTRIBUTE = "heymoa.mcp.usage"
        const val ACTIVE_DELEGATION_ATTRIBUTE = "heymoa.mcp.activeDelegation"
    }
}
