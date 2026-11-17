package com.heymoa.agentchat.presentation.api.dto

import org.springframework.http.ResponseEntity

data class AgentBatchWriteResponse(val items: List<Item>) {
    data class Item(val status: Int, val body: Any) {
        companion object {
            fun of(response: ResponseEntity<*>) =
                Item(response.statusCode.value(), checkNotNull(response.body) { "본문 없는 항목 응답입니다." })
        }
    }
}

data class AgentBatchPatchResponse<T>(
    val data: T,
    val target: AgentWriteResponse.Target,
    val items: List<PatchedItem>,
) {
    data class PatchedItem(val target: AgentWriteResponse.Target, val overwritten: List<String>)
}
