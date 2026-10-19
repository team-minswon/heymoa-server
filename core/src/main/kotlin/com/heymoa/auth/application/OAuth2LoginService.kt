package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.application.dto.OAuth2LoginResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class OAuth2LoginService(
    private val resolveOAuthUserHandler: ResolveOAuthUserHandler,
    private val issueSessionHandler: IssueSessionHandler,
) {
    @Transactional
    operator fun invoke(command: OAuth2LoginCommand): OAuth2LoginResult {
        val resolved = resolveOAuthUserHandler.resolve(command)
        return issueSessionHandler.issue(resolved.userId, command.ipAddress, command.userAgent)
            .copy(newUser = resolved.newUser)
    }
}
