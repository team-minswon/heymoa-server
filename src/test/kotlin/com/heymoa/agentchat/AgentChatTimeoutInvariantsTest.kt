package com.heymoa.agentchat

import com.heymoa.agentchat.application.ToolApprovalEventHandler
import com.heymoa.agentchat.application.dto.SETTLING_EVENTS
import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import com.heymoa.agentchat.presentation.api.AgentChatStreamPump
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * 한 흐름에 걸린 값들의 **관계**를 못박는다. 하나만 바꾸면 다른 값의 전제가 조용히 깨진다.
 *
 * 계약이 정한 값(코드에 없다): web 구간 heartbeat **20초 이하**. 절대 상한 30분은 좀비 스트림 회수용이다.
 */
class AgentChatTimeoutInvariantsTest {
    @Test
    fun `heartbeat 주기는 web 계약 상한보다 짧다`() {
        // 넘으면 프록시·로드 밸런서의 유휴 타임아웃이 정상 스트림을 끊는다.
        assertThat(
            AgentChatStreamPump.DEFAULT_HEARTBEAT_INTERVAL.seconds,
        ).isLessThan(WEB_HEARTBEAT_CONTRACT_MAX_SECONDS)
    }

    /** 승인 대기 중에는 연결이 없다. 그 자리를 지키는 것은 「승인 카드가 스트림을 닫는다」 하나다. */
    @Test
    fun `승인 카드가 스트림을 닫는 집합에 있다`() {
        assertThat(STREAM_CLOSING_EVENTS).contains(ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST)
    }

    /** ai 의 `error` 는 정산은 부르되 닫지 않는다. 뒤에 `turn_failed` 가 이어 오므로 여기서 닫으면 실패 코드를 못 받는다. */
    @Test
    fun `error 는 정산하지만 스트림을 안 닫는다`() {
        assertThat(STREAM_CLOSING_EVENTS).doesNotContain("error")
        assertThat(SETTLING_EVENTS).contains("error").containsAll(STREAM_CLOSING_EVENTS)
    }

    companion object {
        /** contracts/asyncapi-web-server.yml — server는 web에 20초 이하로 comment를 보낸다. */
        private const val WEB_HEARTBEAT_CONTRACT_MAX_SECONDS = 20L
    }
}
