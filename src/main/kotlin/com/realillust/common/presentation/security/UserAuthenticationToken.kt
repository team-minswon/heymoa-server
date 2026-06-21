package com.realillust.common.presentation.security

import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.GrantedAuthority

class UserAuthenticationToken private constructor(
    private val userPrincipal: UserPrincipal,
    private val userAuthorities: Collection<GrantedAuthority> = emptyList(),
) : AbstractAuthenticationToken(userAuthorities) {

    init {
        isAuthenticated = true
    }

    override fun getPrincipal(): UserPrincipal {
        return userPrincipal
    }

    override fun getCredentials(): Any? {
        return null
    }

    override fun getName(): String {
        return userPrincipal.userId.toString()
    }

    companion object {
        fun authenticated(
            userId: Long,
            authorities: Collection<GrantedAuthority> = emptyList(),
        ): UserAuthenticationToken {
            return UserAuthenticationToken(
                userPrincipal = UserPrincipal(userId),
                userAuthorities = authorities,
            )
        }
    }
}
