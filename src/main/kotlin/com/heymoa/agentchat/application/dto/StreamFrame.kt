package com.heymoa.agentchat.application.dto

import java.time.Instant

/**
 * 턴 스트림의 엔트리 하나. [id] 는 Redis Stream entry id(`1735689600000-0`) 그대로이고 SSE 의
 * `id:` 줄로 나간다. [data] 는 ai 가 wire 로 직렬화한 JSON 그대로다.
 */
data class StreamFrame(val id: String, val name: String, val data: String) {
    /** entry id 의 첫 `-` 앞이 ms 다. 워치독이 「마지막 프레임이 언제 것인가」를 여기서 읽는다. */
    val at: Instant get() = Instant.ofEpochMilli(id.substringBefore('-').toLong())
}

/**
 * **스트림을 닫는** 프레임. 이것을 보내면 리더가 나간다.
 *
 * `tool_approval_request` 가 여기 있는 이유: 승인 카드가 그 구간의 마지막 프레임이다. 없으면
 * 브라우저가 아무것도 더 안 오는 연결에 절대 상한까지 매달린다.
 *
 * **`error` 는 여기 없다.** 정산이 뒤에 `turn_failed` 를 쓰므로, `error` 에서 닫으면 화면이
 * 실패 코드를 못 받는다.
 */
val STREAM_CLOSING_EVENTS = setOf("message_end", "turn_failed", "turn_cancelled", "tool_approval_request")

/** 리더가 보내기 **전에** 정산을 부르는 프레임. `error` 는 정산은 부르되 닫지는 않는다. */
val SETTLING_EVENTS = STREAM_CLOSING_EVENTS + "error"
