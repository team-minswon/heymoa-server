package com.heymoa.integration.application

import com.heymoa.integration.application.dto.DesktopConnectionClaim
import com.heymoa.shared.domain.ToolProvider

interface DesktopConnectionPort {
    fun start(state: String, userId: String, workspaceId: String, provider: ToolProvider): String

    /** provider 콜백이 가져온 state 로 흐름을 소비합니다. 흐름이 없으면 null 입니다. */
    fun claimProvider(providerState: String, provider: ToolProvider): DesktopConnectionClaim?

    companion object {
        const val PROVIDER_NONCE_COOKIE_PREFIX = "integration_desktop_oauth_nonce_"
    }
}
