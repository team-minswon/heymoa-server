package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.dto.ScopeTitleProjection
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [ScopeTitleProjection] 으로 나간다. */
data class ScopeTitleRow @QueryProjection constructor(val id: String, val title: String) {
    fun toProjection(): ScopeTitleProjection = ScopeTitleProjection(id, title)
}
