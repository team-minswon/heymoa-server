package com.heymoa.integration.application.dto

import com.heymoa.integration.domain.ToolProvider
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class ToolConnectionStatusProjection @QueryProjection constructor(
    val provider: ToolProvider,
    val connectedBy: String,
    val connectedAt: Instant,
)
