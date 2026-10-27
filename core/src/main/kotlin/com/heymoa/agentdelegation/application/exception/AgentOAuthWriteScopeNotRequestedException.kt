package com.heymoa.agentdelegation.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 에이전트가 쓰기 범위(`mcp:write`)를 요청하지 않은 인가에 할 일 변경 허용을 보냈다(APP-1461). 요청하지 않은 범위는
 * 허락할 수 없다 — 동의 화면은 요청에 쓰기가 있을 때만 허용을 고르게 한다.
 */
class AgentOAuthWriteScopeNotRequestedException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
