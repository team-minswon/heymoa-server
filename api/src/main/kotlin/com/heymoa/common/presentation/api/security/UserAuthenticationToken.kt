package com.heymoa.common.presentation.api.security

import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.GrantedAuthority
import java.time.Instant

class UserAuthenticationToken private constructor(
    private val userPrincipal: UserPrincipal,
    private val userAuthorities: Collection<GrantedAuthority> = emptyList(),
) : AbstractAuthenticationToken(userAuthorities) {

    init {
        isAuthenticated = true
    }

    override fun getPrincipal(): UserPrincipal = userPrincipal

    override fun getCredentials(): Any? = null

    override fun getName(): String = userPrincipal.userId

    companion object {
        fun authenticated(
            userId: String,
            authorities: Collection<GrantedAuthority> = emptyList(),
            tokenExpiresAt: Instant? = null,
        ): UserAuthenticationToken = UserAuthenticationToken(
            userPrincipal = UserPrincipal(userId, tokenExpiresAt),
            userAuthorities = authorities,
        )
    }
}
