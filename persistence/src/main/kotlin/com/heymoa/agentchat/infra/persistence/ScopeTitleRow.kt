package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.dto.ScopeTitleProjection
import com.querydsl.core.annotations.QueryProjection

data class ScopeTitleRow @QueryProjection constructor(val id: String, val title: String) {
    fun toProjection(): ScopeTitleProjection = ScopeTitleProjection(id, title)
}
