package com.heymoa.agentchat

import com.heymoa.agentchat.application.NoteSharedChatLockHandler
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.infra.ai.AgentChatSseClient.Companion.READ_TIMEOUT_MS
import com.heymoa.agentchat.presentation.api.AgentChatController.Companion.SSE_TIMEOUT_MS
import com.heymoa.agentchat.presentation.api.HEARTBEAT_INTERVAL_SECONDS
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import com.heymoa.agentchat.presentation.api.NoteSharedChatController.Companion.SSE_TIMEOUT_MS as SHARED_SSE_TIMEOUT_MS

/**
 * agent 채팅 한 흐름에 걸린 타임아웃 값들의 **관계**를 못박는다. 값이 여섯 군데에 흩어져 있고 서로
 * 물려 있어, 하나만 바꾸면 다른 값의 전제가 조용히 깨진다. 여기서 깨뜨려 드러낸다.
 *
 * | 값 | 현재 | 위치 |
 * | -- | -- | -- |
 * | web SSE emitter 절대 상한 | 30분 | `AgentChatController.SSE_TIMEOUT_MS`, `NoteSharedChatController` |
 * | web 방향 heartbeat 주기 | 10초 | `SseHeartbeat.HEARTBEAT_INTERVAL_SECONDS` |
 * | upstream 유휴 read timeout | 60초 | `AgentChatSseClient.READ_TIMEOUT_MS` |
 * | 입력 잠금 TTL | 300초 | `NoteSharedChatLockHandler.LOCK_TTL_SECONDS` |
 * | 잠금 갱신 주기 | 60초 | `NoteSharedChatLockHandler.LOCK_RENEW_INTERVAL_SECONDS` |
 * | 승인 대기 상한 | 300초 | `ToolApproval.WAIT_TIMEOUT` |
 *
 * 계약이 정한 값(코드에 없다): heymoa-ai keepalive **15초 이하**
 * (contracts/agent-chat.server-ai.asyncapi.yml), web 구간 heartbeat **20초 이하**
 * (contracts/agent-chat.web-server.asyncapi.yml).
 *
 * **역할 분담**: 스트림 수명의 정상 제어는 upstream 유휴 read timeout이 한다. emitter의 절대 상한은
 * 그게 모두 실패했을 때 좀비 스트림을 회수하는 최후 방어선이라 훨씬 길다. 그래서 "중계 총 실행시간
 * 상한"을 따로 두지 않는다 — 클라이언트가 붙어 있고 이벤트가 흐르는 한 긴 스트림은 정상이고,
 * 좀비는 이미 세 겹(취소 확인·read timeout·절대 상한)으로 막힌다.
 */
class AgentChatTimeoutInvariantsTest {
    @Test
    fun `heartbeat 주기는 web 계약 상한보다 짧다`() {
        // 넘으면 프록시·로드 밸런서의 유휴 타임아웃이 정상 스트림을 끊는다.
        assertThat(HEARTBEAT_INTERVAL_SECONDS).isLessThan(WEB_HEARTBEAT_CONTRACT_MAX_SECONDS)
    }

    @Test
    fun `upstream read timeout은 ai keepalive 간격보다 길다`() {
        // 짧으면 승인 대기(interrupt)처럼 이벤트 없는 구간에서 keepalive가 오기 전에 스트림을 끊는다.
        assertThat(READ_TIMEOUT_MS / 1000).isGreaterThan(AI_KEEPALIVE_CONTRACT_MAX_SECONDS)
    }

    @Test
    fun `잠금 갱신 주기는 TTL보다 짧다`() {
        // 같거나 길면 갱신이 오기 전에 잠금이 만료돼 다른 유저가 획득하고, 두 중계가 같은 챗에 쓴다.
        assertThat(NoteSharedChatLockHandler.LOCK_RENEW_INTERVAL_SECONDS)
            .isLessThan(NoteSharedChatLockHandler.LOCK_TTL_SECONDS)
    }

    @Test
    fun `잠금 갱신 주기는 upstream read timeout보다 짧지 않게 유지된다`() {
        // 갱신은 upstream 입력 행이 올 때만 일어난다. read timeout보다 짧게 잡아도 그 사이 행이
        // 없으면 갱신되지 않으므로, 두 값이 같은 눈금(60초)이라는 사실이 TTL 여유의 근거다.
        assertThat(NoteSharedChatLockHandler.LOCK_RENEW_INTERVAL_SECONDS).isEqualTo(READ_TIMEOUT_MS / 1000L)
    }

    @Test
    fun `잠금 TTL은 유휴 스트림이 갱신 없이 버틸 수 있는 시간보다 길다`() {
        // 최악: 갱신 직후 upstream이 조용해지면 read timeout까지 갱신이 없다. 그때도 잠금은 살아야
        // 중계가 자기 잠금으로 정상 종료(해제)한다.
        val worstIdleWithoutRenewSeconds = NoteSharedChatLockHandler.LOCK_RENEW_INTERVAL_SECONDS +
            READ_TIMEOUT_MS / 1000L
        assertThat(NoteSharedChatLockHandler.LOCK_TTL_SECONDS).isGreaterThan(worstIdleWithoutRenewSeconds)
    }

    @Test
    fun `emitter 절대 상한은 승인 대기 상한보다 훨씬 길다`() {
        // 짧으면 승인 카드를 띄워 둔 채 대기하는 정상 흐름이 emitter 만료로 먼저 끊긴다.
        // 개인·공유 두 컨트롤러가 같은 값을 따로 갖고 있어 둘 다 본다.
        assertThat(SSE_TIMEOUT_MS).isEqualTo(SHARED_SSE_TIMEOUT_MS)
        assertThat(SSE_TIMEOUT_MS / 1000).isGreaterThan(ToolApproval.WAIT_TIMEOUT.seconds)
    }

    @Test
    fun `승인 대기 상한과 잠금 TTL은 같다`() {
        // 공유 챗에서 승인 대기 중에도 입력 잠금은 그 유저가 쥐고 있어야 한다. 잠금이 먼저 풀리면
        // 다른 멤버가 입력을 시작해 같은 챗에 두 중계가 붙는다.
        assertThat(ToolApproval.WAIT_TIMEOUT.seconds).isEqualTo(NoteSharedChatLockHandler.LOCK_TTL_SECONDS)
    }

    companion object {
        /** contracts/agent-chat.web-server.asyncapi.yml — server는 web에 20초 이하로 comment를 보낸다. */
        private const val WEB_HEARTBEAT_CONTRACT_MAX_SECONDS = 20L

        /** contracts/agent-chat.server-ai.asyncapi.yml — heymoa-ai는 15초 이하로 comment를 보낸다. */
        private const val AI_KEEPALIVE_CONTRACT_MAX_SECONDS = 15
    }
}
