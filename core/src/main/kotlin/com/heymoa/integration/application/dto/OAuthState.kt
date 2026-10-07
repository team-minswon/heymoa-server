package com.heymoa.integration.application.dto

import com.heymoa.shared.domain.ToolProvider

data class OAuthState(val workspaceId: String, val userId: String, val provider: ToolProvider, val nonce: String)
