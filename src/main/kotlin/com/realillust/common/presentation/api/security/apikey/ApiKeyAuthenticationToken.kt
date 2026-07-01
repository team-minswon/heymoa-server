package com.realillust.common.presentation.api.security.apikey

import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.GrantedAuthority

class ApiKeyAuthenticationToken private constructor(
    private val apiKeyPrincipal: ApiKeyPrincipal,
    authorities: Collection<GrantedAuthority> = emptyList(),
) : AbstractAuthenticationToken(authorities) {

    init {
        isAuthenticated = true
    }

    override fun getPrincipal(): ApiKeyPrincipal = apiKeyPrincipal

    override fun getCredentials(): Any? = null

    override fun getName(): String = apiKeyPrincipal.keyId

    companion object {
        fun authenticated(
            principal: ApiKeyPrincipal,
            authorities: Collection<GrantedAuthority> = emptyList(),
        ): ApiKeyAuthenticationToken = ApiKeyAuthenticationToken(principal, authorities)
    }
}
