package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.application.AgentChatEventBuffer

/**
 * 이어받기 한 벌. **구독과 재생 목록이 한 값인 것이 요점이다** — 갈라 주면 부르는 쪽이
 * 「붙고 나서 읽는다」는 순서를 다시 지켜야 하고, 그 순서가 이 이슈의 유일한 구조적 방어다.
 *
 * [drainThrough] 이하는 큐에서 나와도 버린다. 구독이 재생보다 **먼저** 붙으므로 큐에는
 * 브라우저의 낡은 커서부터가 이미 차 있고, 안 버리면 겹치는 만큼 **답의 꼬리가 두 벌**
 * 그려진다.
 *
 * **빠지는 것이 없는 근거**: `after` 보다 큰 프레임 하나를 `s` 라 하면 — 로그에 있었으면
 * `s ≤ drainThrough` 라 재생으로 나가고 큐에서는 버려지고, 없었으면 `s > drainThrough` 라
 * 재생에는 없고 큐에서 나간다. **두 갈래가 겹치지도 비지도 않는다.**
 */
data class AgentChatEventStream(
    val subscription: AgentChatEventBuffer.Subscription,
    val replay: List<AgentChatEvent>,
    val drainThrough: Long,
    val keepOpen: Boolean,
) : AutoCloseable {
    override fun close() = subscription.close()
}
