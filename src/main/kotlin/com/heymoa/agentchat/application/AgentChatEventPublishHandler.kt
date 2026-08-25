package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import org.springframework.stereotype.Component

/**
 * 프레임 하나가 나가는 **유일한 문**이다. 번호를 달고, 링에 밀고, 굳힐 때가 되면 로그로 넘긴다.
 *
 * 발행부가 넷이다 — 릴레이·취소·워치독·컨트롤러. 각자 [AgentChatEventBuffer]를 직접 부르면
 * **번호 붙이기와 플러시를 넷이 각각 기억해야 하고**, 한 곳이 빠지면 그 프레임만 재생에서
 * 사라진다(오류는 안 난다). 그래서 셋을 한 자리에 묶는다.
 */
@Component
class AgentChatEventPublishHandler(
    private val seqAllocator: AgentChatSeqAllocator,
    private val eventBuffer: AgentChatEventBuffer,
    private val eventLog: AgentChatEventLog,
) {
    /**
     * 번호를 달아 발행한다. **스트림을 닫는 프레임은 그 자리에서 굳힌다** — 주기 플러시를
     * 기다리면 그 사이에 붙은 재접속이 「끝났다」를 못 받아 **절대 상한까지 스피너를 본다.**
     * 게다가 터미널 직후가 곧 릴레이가 죽는 순간이라 그 뒤에 플러시를 부를 사람이 없다.
     */
    fun publish(chatId: String, name: String, data: String) {
        // **번호를 여기서 안 뽑는다.** 뽑아서 넘기면 발행 순서가 번호 순서와 갈린다 —
        // 이유는 [AgentChatEventBuffer.publish] 에 있다.
        eventBuffer.publish(chatId, name, data) { seqAllocator.next(chatId) }
        if (name in STREAM_CLOSING_EVENTS) flushPending(chatId)
    }

    /**
     * 안 굳은 것을 로그로 옮긴다. 주기 호출은 릴레이의 진전 표시가 얹어 부른다 —
     * **`updated_at` 을 미는 주기와 같은 주기**라 새 타이머가 안 생긴다.
     */
    fun flushPending(chatId: String) = eventBuffer.flushPending(chatId, eventLog::appendAll)
}
