package com.heymoa.auth.application

import com.heymoa.integration.application.DesktopConnectionPort
import com.heymoa.integration.application.dto.DesktopConnectionClaim
import com.heymoa.shared.domain.ToolProvider
import org.springframework.stereotype.Component

/** 연동이 소유한 [DesktopConnectionPort] 를 데스크톱 로그인 흐름([DesktopAuthHandler])으로 채운다. */
@Component
class DesktopConnectionAdapter(private val handler: DesktopAuthHandler) : DesktopConnectionPort {
    override fun start(state: String, userId: String, workspaceId: String, provider: ToolProvider): String =
        handler.start(state, null, userId, workspaceId, provider)

    override fun claimProvider(providerState: String, provider: ToolProvider): DesktopConnectionClaim? =
        handler.claimProvider(providerState, provider)?.let { DesktopConnectionClaim(it.state, provider) }
}
