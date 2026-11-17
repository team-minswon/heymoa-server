package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.dto.ToolConnectionStatusProjection
import com.heymoa.shared.domain.ToolProvider
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class ToolConnectionStatusRow @QueryProjection constructor(
    val provider: ToolProvider,
    val connectedBy: String,
    val connectedAt: Instant,
) {
    fun toProjection(): ToolConnectionStatusProjection =
        ToolConnectionStatusProjection(provider, connectedBy, connectedAt)
}
