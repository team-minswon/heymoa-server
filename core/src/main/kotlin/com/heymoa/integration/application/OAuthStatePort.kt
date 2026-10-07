package com.heymoa.integration.application

import com.heymoa.integration.application.dto.OAuthState
import com.heymoa.shared.domain.ToolProvider

/** OAuth 콜백 state 를 서명해 만들고 검증해 푼다. 구현은 infra 의 `OAuthStateCodec` 다. */
interface OAuthStatePort {
    fun encode(workspaceId: String, userId: String, provider: ToolProvider, nonce: String): String

    fun decode(state: String): OAuthState
}
