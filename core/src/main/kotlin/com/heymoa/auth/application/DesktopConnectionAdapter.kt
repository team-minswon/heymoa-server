package com.heymoa.auth.application

import com.heymoa.integration.application.DesktopConnectionPort
import com.heymoa.integration.application.dto.DesktopConnectionClaim
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.user.application.UserRepository
import org.springframework.stereotype.Component

@Component
class DesktopConnectionAdapter(private val handler: DesktopAuthHandler, private val users: UserRepository) :
    DesktopConnectionPort {
    override fun start(state: String, userId: String, workspaceId: String, provider: ToolProvider): String =
        handler.start(state, null, userId, workspaceId, provider, users.findById(userId)?.language)

    override fun claimProvider(providerState: String, provider: ToolProvider): DesktopConnectionClaim? =
        handler.claimProvider(providerState, provider)?.let { DesktopConnectionClaim(it.state, provider) }
}
