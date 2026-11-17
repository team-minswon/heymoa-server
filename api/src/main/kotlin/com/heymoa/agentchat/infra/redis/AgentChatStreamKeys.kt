package com.heymoa.agentchat.infra.redis

import java.time.Duration

/** 키 문자열은 ai 와 같아야 합니다. 한쪽만 바꾸면 프레임이 다른 키에 쌓이고 오류는 나지 않습니다. */
object AgentChatStreamKeys {
    private const val PREFIX = "heymoa:turn:"
    private const val CANCEL_SUFFIX = ":cancel"

    /** 쓸 때마다 다시 겁니다. `XADD` 는 TTL 을 갱신하지 않습니다. */
    val TTL: Duration = Duration.ofSeconds(600)

    const val MAX_LEN = 20_000L

    const val CANCEL_CHANNEL = "heymoa:turn-cancel"

    fun streamKey(turnId: String): String = PREFIX + turnId

    fun heartbeatKey(turnId: String): String = PREFIX + turnId + ":heartbeat"

    fun cancelKey(turnId: String): String = PREFIX + turnId + CANCEL_SUFFIX
}
