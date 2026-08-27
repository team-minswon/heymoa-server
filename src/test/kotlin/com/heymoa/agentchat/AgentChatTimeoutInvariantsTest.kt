package com.heymoa.agentchat

import com.heymoa.agentchat.application.ToolApprovalEventHandler
import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import com.heymoa.agentchat.infra.ai.AgentChatSseClient.Companion.READ_TIMEOUT_MS
import com.heymoa.agentchat.presentation.api.AgentChatController.Companion.SSE_TIMEOUT_MS
import com.heymoa.agentchat.presentation.api.HEARTBEAT_INTERVAL
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * agent 채팅 한 흐름에 걸린 타임아웃 값들의 **관계**를 못박는다. 값이 여러 군데에 흩어져 있고 서로
 * 물려 있어, 하나만 바꾸면 다른 값의 전제가 조용히 깨진다. 여기서 깨뜨려 드러낸다.
 *
 * | 값 | 현재 | 위치 |
 * | -- | -- | -- |
 * | web SSE emitter 절대 상한 | 30분 | `AgentChatController.SSE_TIMEOUT_MS` |
 * | web 방향 heartbeat 주기 | 10초 | `AgentChatStreamPump.HEARTBEAT_INTERVAL` |
 * | upstream 유휴 read timeout | 60초 | `AgentChatSseClient.READ_TIMEOUT_MS` |
 *
 * **승인 대기 상한이 사라졌다**(APP-487). 승인 대기 중에는 이제 **연결이 아예 없어서**
 * 「emitter 가 그 상한보다 길다」는 불변식이 성립할 대상 자체가 없다. 그 자리를 지키는 것은
 * 「승인 카드가 스트림을 닫는다」 하나다.
 *
 * **입력 잠금이 사라졌다.** 공유 회의 챗봇과 함께 갔다 — 잠금은 "여러 멤버가 한 대화에 쓴다"가
 * 있어야 뜻이 있는 물건이고, 대화가 개인 것 하나뿐이면 지킬 대상이 없다. TTL·갱신 주기와
 * 그것들이 서로 물려 있던 불변식 넷도 같이 사라졌다.
 *
 * 계약이 정한 값(코드에 없다): heymoa-ai keepalive **15초 이하**, web 구간 heartbeat **20초 이하**.
 *
 * **역할 분담**: 스트림 수명의 정상 제어는 upstream 유휴 read timeout이 한다. emitter의 절대 상한은
 * 그게 모두 실패했을 때 좀비 스트림을 회수하는 최후 방어선이라 훨씬 길다.
 */
class AgentChatTimeoutInvariantsTest {
    /**
     * 이 값이 이제 **두 가지를 겸한다** — keepalive 주기이면서 구독의 `poll` 대기 시간이다.
     * 펌프가 그만큼 기다려 아무것도 없으면 그것이 곧 「조용하다」라서 comment 한 줄을 쏜다.
     */
    @Test
    fun `heartbeat 주기는 web 계약 상한보다 짧다`() {
        // 넘으면 프록시·로드 밸런서의 유휴 타임아웃이 정상 스트림을 끊는다.
        assertThat(HEARTBEAT_INTERVAL.seconds).isLessThan(WEB_HEARTBEAT_CONTRACT_MAX_SECONDS)
    }

    @Test
    fun `upstream read timeout은 ai keepalive 간격보다 길다`() {
        // 짧으면 승인 대기(interrupt)처럼 이벤트 없는 구간에서 keepalive가 오기 전에 스트림을 끊는다.
        assertThat(READ_TIMEOUT_MS / 1000).isGreaterThan(AI_KEEPALIVE_CONTRACT_MAX_SECONDS)
    }

    /**
     * **승인 대기 상한이 없어졌다**(APP-487). 그래서 「emitter 가 그것보다 길다」는 불변식이
     * 성립할 대상 자체가 사라졌다 — 이제 승인 대기 중에는 **연결이 아예 없다.**
     *
     * 그 자리를 지키는 것은 「승인 카드가 스트림을 닫는다」 하나이고, 그것이 없으면 브라우저가
     * 아무것도 더 안 오는 연결에 절대 상한까지 매달린다.
     */
    @Test
    fun `승인 카드가 스트림을 닫는 집합에 있다`() {
        assertThat(STREAM_CLOSING_EVENTS).contains(ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST)
    }

    /** **ai 의 `error` 는 여기 없다.** 뒤에 `turn_failed` 가 이어 오므로 여기서 닫으면 실패 코드를 못 받는다. */
    @Test
    fun `error 는 스트림을 안 닫는다`() {
        assertThat(STREAM_CLOSING_EVENTS).doesNotContain("error")
    }

    companion object {
        /** contracts/asyncapi-web-server.yml — server는 web에 20초 이하로 comment를 보낸다. */
        private const val WEB_HEARTBEAT_CONTRACT_MAX_SECONDS = 20L

        /** contracts/asyncapi-server-ai.yml — heymoa-ai는 15초 이하로 comment를 보낸다. */
        private const val AI_KEEPALIVE_CONTRACT_MAX_SECONDS = 15
    }
}
