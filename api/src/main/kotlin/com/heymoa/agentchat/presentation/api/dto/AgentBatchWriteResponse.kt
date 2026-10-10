package com.heymoa.agentchat.presentation.api.dto

import org.springframework.http.ResponseEntity

/**
 * 항목마다 따로 반영한 일괄 쓰기의 응답입니다. [items] 는 요청 항목과 같은 순서이고, 항목 하나가 그 항목을 단건 쓰기로
 * 보냈을 때와 같은 상태([Item.status])와 본문([Item.body] — 성공이면 `AgentWriteResponse` 를 담은 `AppResponse`, 실패면
 * 오류 `AppResponse`)입니다. 일부 항목이 권한·상태로 거절돼도 나머지는 반영됩니다.
 */
data class AgentBatchWriteResponse(val items: List<Item>) {
    /** 같은 승인으로 다시 오면 [body] 는 저장한 JSON 그대로입니다. 그래서 타입을 좁히지 않습니다. */
    data class Item(val status: Int, val body: Any) {
        companion object {
            fun of(response: ResponseEntity<*>) =
                Item(response.statusCode.value(), checkNotNull(response.body) { "본문 없는 항목 응답입니다." })
        }
    }
}

/**
 * 한 트랜잭션에서 여러 항목을 바꾼 수정 쓰기의 응답입니다. 전부 반영됐거나 전부 안 됐고, 안 됐으면 오류 응답입니다.
 * [data] 는 바뀐 뒤의 전체, [target] 은 그 전체(예: 검토)이고, [items] 는 요청 항목 순서대로 바뀐 항목과 그 항목에서
 * 승인 뒤 누가 바꾼 값을 덮은 필드 이름입니다.
 */
data class AgentBatchPatchResponse<T>(
    val data: T,
    val target: AgentWriteResponse.Target,
    val items: List<PatchedItem>,
) {
    data class PatchedItem(val target: AgentWriteResponse.Target, val overwritten: List<String>)
}
