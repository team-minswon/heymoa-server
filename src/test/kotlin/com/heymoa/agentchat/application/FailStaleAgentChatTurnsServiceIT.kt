package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.TurnStreams
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 1초 워치독. 브라우저가 없을 때 정산하는 유일한 손이고, 프로세스가 죽어 종료 프레임이
 * 영영 안 오는 턴을 5분 침묵으로 걷는다.
 */
class FailStaleAgentChatTurnsServiceIT(
    private val service: FailStaleAgentChatTurnsService,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val messageJpaRepository: AgentChatMessageJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val streams: TurnStreams,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    private fun turn(): Pair<String, String> {
        val f: MemberWithNote = fixtures.memberWithNote()
        val chatId =
            requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)
        return chatId to startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
    }

    private fun row(turnId: String) = requireNotNull(turnRepository.findById(turnId))

    private fun contents(chatId: String, role: AgentChatMessageRole) =
        messageJpaRepository.findAll().filter { it.chatId == chatId && it.role == role }.map { it.content }

    private fun ago(duration: Duration): Instant = Instant.now().minus(duration)

    private fun touchUpdatedAt(turnId: String, at: Instant) {
        jdbcTemplate.update("update agent_chat_turns set updated_at = ? where id = ?", Timestamp.from(at), turnId)
    }

    /** 1 */
    @Test
    fun `리더 없이 끝난 턴을 한 tick 에 굳힌다`() {
        val (chatId, turnId) = turn()
        streams.xadd(turnId, AgentChatFrames.token("안"), AgentChatFrames.messageEnd("안녕"))

        assertThat(service()).isEqualTo(1)

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(contents(chatId, AgentChatMessageRole.ASSISTANT)).containsExactly("안녕")
    }

    /** 2 */
    @Test
    fun `꼬리가 6분 전 token 이면 타임아웃으로 굳히고 부분 답을 남긴다`() {
        val (chatId, turnId) = turn()
        val sixMinutesAgo = ago(Duration.ofMinutes(6)).toEpochMilli()
        streams.xaddAt(turnId, sixMinutesAgo, AgentChatFrames.token("부분"))
        streams.xaddAt(turnId, sixMinutesAgo + 1, AgentChatFrames.token(" 답"))

        assertThat(service()).isEqualTo(1)

        val settled = row(turnId)
        assertThat(settled.status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(settled.failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
        assertThat(contents(chatId, AgentChatMessageRole.ASSISTANT)).containsExactly("부분 답")
        assertThat(streams.last(turnId)?.name).isEqualTo("turn_failed")
    }

    /** 3 */
    @Test
    fun `꼬리가 1분 전 token 이면 그대로 둔다`() {
        val (_, turnId) = turn()
        streams.xaddAt(turnId, ago(Duration.ofMinutes(1)).toEpochMilli(), AgentChatFrames.token("안"))

        assertThat(service()).isZero()

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** 4 */
    @Test
    fun `키가 없고 updated_at 이 6분 전이면 타임아웃으로 굳히고 새 키에 turn_failed 를 쓴다`() {
        val (_, turnId) = turn()
        touchUpdatedAt(turnId, ago(Duration.ofMinutes(6)))

        assertThat(service()).isEqualTo(1)

        assertThat(row(turnId).failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
        assertThat(streams.names(turnId)).containsExactly("turn_failed")
    }

    /** 5 */
    @Test
    fun `키가 없고 updated_at 이 1분 전이면 그대로 둔다`() {
        val (_, turnId) = turn()
        touchUpdatedAt(turnId, ago(Duration.ofMinutes(1)))

        assertThat(service()).isZero()

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(streams.exists(turnId)).isFalse()
    }

    /** 6 — 사람을 기다리는 것은 정상이다. */
    @Test
    fun `승인 대기 턴은 카드가 6분 전이어도 안 본다`() {
        val (_, turnId) = turn()
        streams.xaddAt(
            turnId,
            ago(Duration.ofMinutes(6)).toEpochMilli(),
            AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-w", "linear.create_issue"),
        )
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        assertThat(service()).isZero()

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    /** 7 */
    @Test
    fun `꼬리가 카드면 승인 대기로 굳히고 승인 행을 만든다`() {
        val (_, turnId) = turn()
        streams.xadd(
            turnId,
            AgentChatFrames.toolCallStart("tc-w", "linear.create_issue", args = mapOf("title" to "배포")),
            AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-w", "linear.create_issue", "이슈 생성"),
        )

        assertThat(service()).isEqualTo(1)

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
        assertThat(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID)?.status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    /** 8 — 한 턴의 실패가 tick 을 죽이면 나머지 턴이 영영 안 굳는다. */
    @Test
    fun `턴 셋 중 하나가 던져도 나머지 둘은 정산된다`() {
        val (_, broken) = turn()
        val (_, first) = turn()
        val (_, second) = turn()
        streams.corrupt(broken)
        streams.xadd(first, AgentChatFrames.messageEnd("하나"))
        streams.xadd(second, AgentChatFrames.messageEnd("둘"))

        assertThat(service()).isEqualTo(2)

        assertThat(row(broken).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(row(first).status).isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(row(second).status).isEqualTo(AgentChatTurnStatus.COMPLETED)
    }

    /** 9 — 두 인스턴스가 같은 초에 봐도 한 번이다. */
    @Test
    fun `같은 tick 을 스레드 둘이 돌려도 행 한 벌이다`() {
        val (chatId, turnId) = turn()
        streams.xadd(turnId, AgentChatFrames.thinking("생각"), AgentChatFrames.messageEnd("답"))
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map {
                pool.submit(
                    Callable {
                        gate.await()
                        service()
                    },
                )
            }
            gate.countDown()
            assertThat(results.sumOf { it.get(20, TimeUnit.SECONDS) }).isEqualTo(1)
        } finally {
            pool.shutdownNow()
        }
        assertThat(messageJpaRepository.findAll().filter { it.chatId == chatId }.map { it.role })
            .containsExactly(AgentChatMessageRole.USER, AgentChatMessageRole.THINKING, AgentChatMessageRole.ASSISTANT)
    }

    companion object {
        private const val APPROVAL_ID = "0K9GVJT2C4AP1"
    }
}
