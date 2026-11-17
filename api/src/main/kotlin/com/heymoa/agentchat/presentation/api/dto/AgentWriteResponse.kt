package com.heymoa.agentchat.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.agentchat.domain.AgentWriteTargetKind

/** [overwritten] 은 바꾼 필드만 덮는 수정 쓰기에만 있고, 승인 뒤 누가 바꾼 값을 덮은 필드 이름입니다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class AgentWriteResponse<T>(val data: T, val target: Target, val overwritten: List<String>? = null) {
    data class Target(val kind: AgentWriteTargetKind, val id: String)

    companion object {
        fun <T> of(data: T, kind: AgentWriteTargetKind, id: String) = AgentWriteResponse(data, Target(kind, id))

        fun <T> patched(data: T, kind: AgentWriteTargetKind, id: String, overwritten: List<String>) =
            AgentWriteResponse(data, Target(kind, id), overwritten)
    }
}
