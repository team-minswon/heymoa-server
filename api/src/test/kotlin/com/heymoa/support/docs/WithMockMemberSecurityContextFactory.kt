package com.heymoa.support.docs

import com.heymoa.common.presentation.api.security.UserAuthenticationToken
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.test.context.support.WithSecurityContextFactory

class WithMockMemberSecurityContextFactory : WithSecurityContextFactory<WithMockMember> {
    override fun createSecurityContext(annotation: WithMockMember): SecurityContext =
        SecurityContextHolder.createEmptyContext().apply {
            authentication = UserAuthenticationToken.authenticated(annotation.userId)
        }
}
