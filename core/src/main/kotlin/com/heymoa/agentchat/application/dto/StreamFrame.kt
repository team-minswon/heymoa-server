package com.heymoa.agentchat.application.dto

import java.time.Instant

/**
 * 턴 스트림의 엔트리 하나. [id] 는 Redis Stream entry id(`1735689600000-0`) 그대로이고 SSE 의
 * `id:` 줄로 나간다. [data] 는 ai 가 wire 로 직렬화한 JSON 그대로다.
 */
data class StreamFrame(val id: String, val name: String, val data: String) {
    /** entry id 의 첫 `-` 앞이 ms 다. */
    val at: Instant get() = Instant.ofEpochMilli(id.substringBefore('-').toLong())
}
