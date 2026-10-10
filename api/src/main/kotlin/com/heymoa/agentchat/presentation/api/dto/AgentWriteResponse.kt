package com.heymoa.agentchat.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.agentchat.domain.AgentWriteTargetKind

/**
 * 에이전트 쓰기의 성공 응답입니다. [data] 는 공개 경로와 같은 응답이고(이메일은 뺀 모양), [target] 은 무엇이 바뀌었는지를
 * server 가 정한 값으로 알립니다. [overwritten] 은 바꾼 필드만 덮어쓰는 수정 쓰기에만 있고, 승인 뒤에 누가 바꾼 값을 덮은
 * 필드 이름입니다. 비어 있으면 아무것도 덮지 않았습니다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class AgentWriteResponse<T>(val data: T, val target: Target, val overwritten: List<String>? = null) {
    data class Target(val kind: AgentWriteTargetKind, val id: String)

    companion object {
        fun <T> of(data: T, kind: AgentWriteTargetKind, id: String) = AgentWriteResponse(data, Target(kind, id))

        fun <T> patched(data: T, kind: AgentWriteTargetKind, id: String, overwritten: List<String>) =
            AgentWriteResponse(data, Target(kind, id), overwritten)
    }
}
