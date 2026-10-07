package com.heymoa.integration.application.dto

import com.heymoa.shared.domain.ToolProvider
import java.time.Instant

data class ToolConnectionStatusProjection(
    val provider: ToolProvider,
    val connectedBy: String,
    val connectedAt: Instant,
)
