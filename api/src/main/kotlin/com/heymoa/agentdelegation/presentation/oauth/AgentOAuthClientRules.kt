package com.heymoa.agentdelegation.presentation.oauth

import java.net.URI

/** loopback 은 포트와 상관없이 같은 주소로 봅니다(RFC 8252 7.3). SAS 기본 검증기는 `127.0.0.1` 만 포트를 무시하는데 Claude Code 는 `localhost` 를 씁니다. */
object AgentOAuthClientRules {
    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "[::1]", "::1")

    fun isLoopback(uri: URI): Boolean = uri.scheme == "http" && uri.host?.lowercase() in LOOPBACK_HOSTS

    fun matchesRegistered(requested: String, registered: Set<String>): Boolean {
        if (requested in registered) return true
        val req = parse(requested) ?: return false
        if (!isLoopback(req)) return false
        return registered.mapNotNull(::parse).any { isLoopback(it) && sameExceptPort(it, req) }
    }

    /** 쉼표가 든 주소는 거절합니다. SAS JDBC 저장소가 주소 목록을 쉼표로 이어 저장하고 다시 나눠, 주소 하나가 둘이 됩니다. */
    fun isRegistrable(redirectUri: String, allowedHosts: Set<String>): Boolean {
        if (',' in redirectUri) return false
        val uri = parse(redirectUri) ?: return false
        if (uri.rawUserInfo != null) return false
        if (isLoopback(uri)) return true
        return uri.scheme == "https" && uri.host?.lowercase() in allowedHosts.map { it.lowercase() }
    }

    /** SAS 저장 열 길이(`client_name` 200자, 쉼표로 이은 `redirect_uris` 1,000자). 넘으면 OAuth 오류가 아니라 DB 예외가 납니다. */
    fun fitsStorage(clientName: String?, redirectUris: Collection<String>): Boolean =
        (clientName?.length ?: 0) <= MAX_CLIENT_NAME && redirectUris.joinToString(",").length <= MAX_REDIRECT_URIS

    const val MAX_CLIENT_NAME = 200
    const val MAX_REDIRECT_URIS = 1000

    fun isRegistrableScope(scopes: Collection<String>, allowed: Set<String>): Boolean = scopes.all { it in allowed }

    fun isRegistrableAuthMethod(method: String?): Boolean =
        method == null || method in setOf("none", "client_secret_basic", "client_secret_post")

    fun isRegistrableGrantTypes(grantTypes: Collection<String>): Boolean =
        grantTypes.all { it == "authorization_code" || it == "refresh_token" }

    fun isAcceptableResource(values: Collection<String>, resource: String): Boolean = values.all { it == resource }

    private fun sameExceptPort(a: URI, b: URI): Boolean = a.scheme == b.scheme &&
        a.host.equals(b.host, ignoreCase = true) &&
        a.rawPath.orEmpty() == b.rawPath.orEmpty() &&
        a.rawQuery == b.rawQuery

    private fun parse(value: String): URI? = runCatching { URI(value) }.getOrNull()?.takeIf { it.fragment == null }
}
