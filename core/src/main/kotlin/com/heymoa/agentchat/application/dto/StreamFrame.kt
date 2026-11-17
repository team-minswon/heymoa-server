package com.heymoa.agentchat.application.dto

import java.time.Instant

/** [id] 는 Redis Stream entry id(`1735689600000-0`) 그대로이고 SSE 의 `id:` 줄로 나갑니다. 첫 `-` 앞이 ms 입니다. */
data class StreamFrame(val id: String, val name: String, val data: String) {
    val at: Instant get() = Instant.ofEpochMilli(id.substringBefore('-').toLong())
}
