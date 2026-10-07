package com.heymoa.integration.application

import com.heymoa.integration.application.dto.DesktopConnectionClaim
import com.heymoa.shared.domain.ToolProvider

/**
 * 데스크톱 도구 연결이 인증의 데스크톱 로그인 흐름에 기대는 두 자리. 연동이 소유하고 인증이 구현한다 — 인증 → 연동
 * 한 방향만 남기려는 포트라 구현이 하나여도 둔다.
 */
interface DesktopConnectionPort {
    /** 워크스페이스·provider 에 묶인 일회용 ticket 을 발급한다. */
    fun start(state: String, userId: String, workspaceId: String, provider: ToolProvider): String

    /** provider 콜백이 가져온 state 로 흐름을 소비한다. 흐름이 없으면 null. */
    fun claimProvider(providerState: String, provider: ToolProvider): DesktopConnectionClaim?

    companion object {
        const val PROVIDER_NONCE_COOKIE_PREFIX = "integration_desktop_oauth_nonce_"
    }
}
