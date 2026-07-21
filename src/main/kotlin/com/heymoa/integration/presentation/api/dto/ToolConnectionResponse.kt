package com.heymoa.integration.presentation.api.dto

import com.heymoa.integration.application.dto.ToolConnectionStatusResult
import com.heymoa.integration.domain.ToolProvider
import java.time.Instant

data class ToolConnectionResponse(
    val provider: ToolProvider,
    val connected: Boolean,
    val scope: String?,
    val connectedAt: Instant?,
) {
    companion object {
        fun from(result: ToolConnectionStatusResult): ToolConnectionResponse = ToolConnectionResponse(
            provider = result.provider,
            connected = result.connected,
            scope = result.scope,
            connectedAt = result.connectedAt,
        )
    }
}
