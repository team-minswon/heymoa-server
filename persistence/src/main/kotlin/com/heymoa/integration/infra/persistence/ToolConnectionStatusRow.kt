package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.dto.ToolConnectionStatusProjection
import com.heymoa.shared.domain.ToolProvider
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [ToolConnectionStatusProjection] 으로 나간다. */
data class ToolConnectionStatusRow @QueryProjection constructor(
    val provider: ToolProvider,
    val connectedBy: String,
    val connectedAt: Instant,
) {
    fun toProjection(): ToolConnectionStatusProjection =
        ToolConnectionStatusProjection(provider, connectedBy, connectedAt)
}
