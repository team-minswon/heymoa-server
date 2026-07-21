package com.heymoa.agentchat.application.dto

/**
 * agent 채팅 요청에 동봉할 provider별 단기 access token. toString은 값을 마스킹해
 * 로그·예외에 토큰이 노출되지 않게 한다(계약 경계 규칙).
 */
data class ToolCredentialsResult(val credentials: Map<String, String>) {
    fun isEmpty(): Boolean = credentials.isEmpty()

    override fun toString(): String = "ToolCredentialsResult(providers=${credentials.keys}, values=***MASKED***)"
}
