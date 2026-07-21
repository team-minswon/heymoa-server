package com.heymoa.integration.infra

import com.heymoa.integration.domain.ToolProvider

data class OAuthState(val userId: String, val provider: ToolProvider, val nonce: String)
