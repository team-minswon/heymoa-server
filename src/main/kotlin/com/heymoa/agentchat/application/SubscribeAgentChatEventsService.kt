package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventStream
import com.heymoa.agentchat.application.dto.EVENT_STREAM_RESYNC
import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import org.springframework.stereotype.Service

/**
 * 끊겼다 돌아온 브라우저가 이어받을 자리를 만든다. **이 서비스가 `GET /events` 의 유일한 문이다.**
 *
 * 순서가 셋이고 그 순서 자체가 설계다.
 *
 * ```
 * ① 큐에 붙는다        ② 로그를 읽는다              ③ 계획을 낸다
 *    (여기가 먼저다)       목록 · 바닥 · 마지막 번호      재생 + 드레인 경계 + 열어 둘까
 * ```
 *
 * **①이 ②보다 먼저인 것이 규칙이다.** 반대로 하면 그 틈에 발행된 프레임이 로그에도 큐에도
 * 안 들어가 **통째로 샌다.** 이 실패는 **안 보인다** — 브라우저는 「그 사이엔 아무것도
 * 없었다」로 읽는다. 순서가 유일한 방어다.
 */
@Service
class SubscribeAgentChatEventsService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val eventBuffer: AgentChatEventBuffer,
    private val eventLog: AgentChatEventLog,
    private val turnRepository: AgentChatTurnRepository,
) {
    /**
     * ★ **검증이 구독보다 먼저다.** 이 서비스가 돌아온 뒤에야 컨트롤러가 emitter 를 만들므로,
     * 여기서 던지는 것이 곧 「스트림을 반쯤 열지 않고 오류로 답한다」이다.
     */
    operator fun invoke(userId: String, chatId: String, after: Long): AgentChatEventStream {
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)

        // ① 붙는다. **읽기보다 먼저다** — 순서를 뒤집으면 그 틈의 프레임이 샌다.
        val subscription = eventBuffer.subscribe(chatId)
        return runCatching { plan(chatId, after, subscription) }
            // 계획을 못 냈으면 구독을 떼고 나간다. 안 떼면 보관 만료 청소가 이 대화를 영영 건너뛴다.
            .onFailure { subscription.close() }
            .getOrThrow()
    }

    private fun plan(
        chatId: String,
        after: Long,
        subscription: AgentChatEventBuffer.Subscription,
    ): AgentChatEventStream {
        // ② 목록과 바닥을 **한 값으로** 집는다. 갈라 읽으면 그 사이에 앞이 잘려
        // 「바닥은 옛것, 목록은 새것」이 되고, 중간이 빠진 목록이 바닥 검사를 통과한다.
        val replay = eventLog.readAfter(chatId, after)

        // 바닥 아래면 재생으로 못 메운다. **먼저** 말한다 — 번호를 새로 안 뽑고 바닥을 그대로 쓴다.
        val resync = if (after < replay.floor) {
            listOf(AgentChatEvent(chatId, replay.floor, EVENT_STREAM_RESYNC, "{}"))
        } else {
            emptyList()
        }
        val frames = resync + replay.events

        // **`WAITING_APPROVAL` 은 여기서 「도는 턴」이 아니다.** 이 자리의 질문은 「이 연결로
        // 더 올 것이 있나」이고, 답은 없다 — 다음 프레임은 승인 요청의 응답으로 온다. 열어 두면
        // 답 안 한 카드마다 구독이 절대 상한까지 살고 하트비트가 화면의 재연결을 막는다.
        val running = turnRepository.findLiveByChatId(chatId)?.status == AgentChatTurnStatus.IN_PROGRESS
        val closed = frames.any { it.name in STREAM_CLOSING_EVENTS }

        return AgentChatEventStream(
            subscription = subscription,
            replay = frames,
            // 재생이 비면 브라우저 커서가 그대로다 — 바닥이 올라갔으면 그쪽이 새 커서다.
            drainThrough = replay.events.lastOrNull()?.seq ?: maxOf(after, replay.floor),
            keepOpen = running && !closed,
        )
    }
}
