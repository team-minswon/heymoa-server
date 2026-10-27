package com.heymoa.agentdelegation.domain

/**
 * 외부 에이전트 OAuth 범위(APP-1461). 읽기는 늘 허락하고, 쓰기는 동의 화면에서 사람이 할 일 변경을 허용할 때만 허락한다.
 * 인가 서버 설정과 동의 처리가 같은 값을 쓰도록 여기 둔다.
 */
object AgentOAuthScopes {
    const val READ = "mcp:read"
    const val WRITE = "mcp:write"

    val ALL: Set<String> = setOf(READ, WRITE)

    /** 허락할 범위. 할 일 변경을 허용했으면 쓰기를 더한다. */
    fun granted(allowsTaskChanges: Boolean): Set<String> = if (allowsTaskChanges) ALL else setOf(READ)
}
