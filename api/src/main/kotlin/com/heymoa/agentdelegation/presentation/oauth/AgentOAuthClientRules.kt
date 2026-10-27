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

    /**
     * 등록할 수 있는 돌아갈 주소인가. loopback 의 http 는 포트·경로와 상관없이 받고, https 는 허용 호스트와 정확히 같을 때만
     * 받는다. 그 밖(원격 http, `javascript:`·`data:`, 사용자 정보가 든 주소)은 거절한다.
     *
     * **쉼표가 든 주소도 거절한다.** SAS JDBC 저장소는 주소 목록을 쉼표로 이어 저장하고 쉼표로 다시 나눈다 —
     * `http://127.0.0.1/cb,https://evil.example/cb` 하나가 저장 뒤 주소 둘이 되어 https 허용 목록을 우회한다.
     */
    fun isRegistrable(redirectUri: String, allowedHosts: Set<String>): Boolean {
        if (',' in redirectUri) return false
        val uri = parse(redirectUri) ?: return false
        if (uri.rawUserInfo != null) return false
        if (isLoopback(uri)) return true
        return uri.scheme == "https" && uri.host?.lowercase() in allowedHosts.map { it.lowercase() }
    }

    /**
     * 저장 열 길이 안인가(`client_name` 200자, 쉼표로 이은 `redirect_uris` 1,000자). 넘는 요청을 그대로 두면 OAuth 오류가
     * 아니라 DB 예외로 터진다.
     */
    fun fitsStorage(clientName: String?, redirectUris: Collection<String>): Boolean =
        (clientName?.length ?: 0) <= MAX_CLIENT_NAME && redirectUris.joinToString(",").length <= MAX_REDIRECT_URIS

    const val MAX_CLIENT_NAME = 200
    const val MAX_REDIRECT_URIS = 1000

    /** 등록에서 받는 scope 는 [allowed] 의 부분집합이다(`mcp:read`·`mcp:write`). 비어 있어도 된다. */
    fun isRegistrableScope(scopes: Collection<String>, allowed: Set<String>): Boolean = scopes.all { it in allowed }

    /** 공개 클라이언트(`none`)와 client secret 방식만 받는다. 비어 있으면 SAS 가 `client_secret_basic` 으로 채운다. */
    fun isRegistrableAuthMethod(method: String?): Boolean =
        method == null || method in setOf("none", "client_secret_basic", "client_secret_post")

    /** 인가 코드와 그 갱신만 쓴다. 비어 있으면 SAS 가 인가 코드로 채운다. */
    fun isRegistrableGrantTypes(grantTypes: Collection<String>): Boolean =
        grantTypes.all { it == "authorization_code" || it == "refresh_token" }

    /**
     * 인가·토큰 요청의 `resource`(RFC 8707, APP-886). 없으면 받는다 — 보호 리소스가 `/mcp` 하나라 다른 대상용 토큰이 생길 수
     * 없다. 있으면 모든 값이 우리 MCP 주소와 정확히 같아야 한다. 사양은 클라이언트가 보내라고(MUST) 하지만, 안 보내는
     * 클라이언트 하나 때문에 연결이 깨지지 않게 관대하게 받는다.
     */
    fun isAcceptableResource(values: Collection<String>, resource: String): Boolean = values.all { it == resource }

    private fun sameExceptPort(a: URI, b: URI): Boolean = a.scheme == b.scheme &&
        a.host.equals(b.host, ignoreCase = true) &&
        a.rawPath.orEmpty() == b.rawPath.orEmpty() &&
        a.rawQuery == b.rawQuery

    private fun parse(value: String): URI? = runCatching { URI(value) }.getOrNull()?.takeIf { it.fragment == null }
}
