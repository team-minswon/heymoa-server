package com.heymoa.integration.application

import com.heymoa.integration.application.dto.OAuthState
import com.heymoa.shared.domain.ToolProvider

interface OAuthStatePort {
    fun encode(workspaceId: String, userId: String, provider: ToolProvider, nonce: String): String

    fun decode(state: String): OAuthState
}
