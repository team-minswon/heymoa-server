package com.heymoa.agentchat.infra.redis

import java.time.Duration

/**
 * 턴 스트림의 키·수명·상한. ai 와 같은 문자열이다 — 한쪽만 바꾸면 프레임이 서로 다른 키에
 * 쌓이고 오류는 안 난다.
 */
object AgentChatStreamKeys {
    private const val PREFIX = "heymoa:turn:"
    private const val CANCEL_SUFFIX = ":cancel"

    /** 쓸 때마다 다시 건다. `XADD` 는 TTL 을 갱신하지 않는다. */
    val TTL: Duration = Duration.ofSeconds(600)

    /** 상한이 아니라 안전밸브다. `MAXLEN ~` 이라 실제 길이가 조금 넘을 수 있다. */
    const val MAX_LEN = 20_000L

    /** 취소 키를 세운 뒤 턴 id 를 알리는 채널이다. 알림은 가속이고 정본은 취소 키다. */
    const val CANCEL_CHANNEL = "heymoa:turn-cancel"

    fun streamKey(turnId: String): String = PREFIX + turnId

    fun heartbeatKey(turnId: String): String = PREFIX + turnId + ":heartbeat"

    fun cancelKey(turnId: String): String = PREFIX + turnId + CANCEL_SUFFIX
}
