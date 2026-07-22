package com.heymoa.integration.application.dto

import com.heymoa.integration.domain.ToolProvider
import java.time.Instant

data class ToolConnectionStatusResult(
    val provider: ToolProvider,
    val connected: Boolean,
    val scope: String?,
    val connectedAt: Instant?,
)
