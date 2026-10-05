package com.heymoa.agentdelegation.presentation.oauth

import java.net.URI

/**
 * 외부 에이전트 클라이언트의 돌아갈 주소(redirect) 규칙. SAS 와 무관한 순수 함수로 두어 단위 시험한다.
 *
 * loopback 은 포트와 상관없이 같은 주소로 본다(RFC 8252 7.3) — CLI 에이전트는 로그인할 때마다 빈 포트를 잡는다.
 * SAS 기본 검증기는 `127.0.0.1` 만 포트를 무시하는데, Claude Code 는 `localhost` 를 쓴다.
 */
object AgentOAuthClientRules {
    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "[::1]", "::1")

    fun isLoopback(uri: URI): Boolean = uri.scheme == "http" && uri.host?.lowercase() in LOOPBACK_HOSTS

    /** 요청한 주소가 등록한 주소 중 하나와 같은가. loopback 이면 포트만 달라도 같다고 본다. */
    fun matchesRegistered(requested: String, registered: Set<String>): Boolean {
        if (requested in registered) return true
        val req = parse(requested) ?: return false
        if (!isLoopback(req)) return false
        return registered.mapNotNull(::parse).any { isLoopback(it) && sameExceptPort(it, req) }
    }

    private fun sameExceptPort(a: URI, b: URI): Boolean = a.scheme == b.scheme &&
        a.host.equals(b.host, ignoreCase = true) &&
        a.rawPath.orEmpty() == b.rawPath.orEmpty() &&
        a.rawQuery == b.rawQuery

    private fun parse(value: String): URI? = runCatching { URI(value) }.getOrNull()?.takeIf { it.fragment == null }
}
