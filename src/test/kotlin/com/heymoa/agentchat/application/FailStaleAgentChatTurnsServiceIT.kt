package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.redis.AgentChatStreamKeys
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.agentchat.infra.redis.AgentChatStreamWriter
import com.heymoa.shared.infra.AgentChatTurnWatchdogProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.AgentChatMessageStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.ToolApprovalStore
import com.heymoa.support.fixture.TurnStreams
import com.heymoa.support.log.LogCapture
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.sql.Timestamp
import java.time.Clock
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
    private val settleHandler: SettleAgentChatTurnHandler,
    private val redis: StringRedisTemplate,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val messageStore: AgentChatMessageStore,
    private val toolApprovalStore: ToolApprovalStore,
    private val streams: TurnStreams,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
    private val reader: AgentChatStreamReader,
    private val writer: AgentChatStreamWriter,
    private val agentChatRepository: AgentChatRepository,
    private val memberNames: WorkspaceMemberNameHandler,
    private val parser: AgentChatEventParser,
    private val turnRows: TurnRows,
    private val toolApprovals: ToolApprovals,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val metrics: AgentChatMetrics,
    private val turnMetrics: AgentChatTurnMetrics,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    private var valkeyDown = false

    private fun down(): Nothing = throw RedisConnectionFailureException("Valkey 다운")

    /** Valkey 가 죽으면 읽기도 쓰기도 던진다. 워치독과 정산 둘 다 같은 스트림을 본다. */
    private val downableReader by lazy {
        spyk(reader).also {
            every { it.tail(any()) } answers { if (valkeyDown) down() else callOriginal() }
            every { it.readAll(any()) } answers { if (valkeyDown) down() else callOriginal() }
        }
    }
    private val downableWriter by lazy {
        spyk(writer).also {
            every { it.append(any(), any(), any()) } answers { if (valkeyDown) down() else callOriginal() }
            every { it.markCancelled(any()) } answers { if (valkeyDown) down() else callOriginal() }
        }
    }
    private val downableWatchdog: FailStaleAgentChatTurnsService by lazy {
        val settle = SettleAgentChatTurnHandler(
            downableReader,
            downableWriter,
            turnRepository,
            agentChatRepository,
            memberNames,
            parser,
            turnRows,
            toolApprovals,
            appendAgentChatMessageHandler,
            metrics,
            turnMetrics,
            objectMapper,
            clock,
            transactionTemplate,
            mockk(relaxed = true),
            mockk(relaxed = true),
        )
        FailStaleAgentChatTurnsService(turnRepository, downableReader, downableWriter, settle, clock, turnMetrics)
    }

    private fun row(turnId: String) = requireNotNull(turnRepository.findById(turnId))

    private fun contents(chatId: String, role: AgentChatMessageRole) =
        messageStore.findAll().filter { it.chatId == chatId && it.role == role }.map { it.content }

    private fun ago(duration: Duration): Instant = Instant.now().minus(duration)

    private fun touchUpdatedAt(turnId: String, at: Instant) {
        jdbcTemplate.update("update agent_chat_turns set updated_at = ? where id = ?", Timestamp.from(at), turnId)
    }

    /** 1 */
    @Test
    fun `리더 없이 끝난 턴을 한 tick 에 굳힌다`() {
        val (_, chatId, turnId) = fixtures.liveTurn()
        streams.xadd(turnId, AgentChatFrames.token("안"), AgentChatFrames.messageEnd("안녕"))

        assertThat(service()).isEqualTo(1)

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(contents(chatId, AgentChatMessageRole.ASSISTANT)).containsExactly("안녕")
    }

    /** 2 — 행은 프레임보다 먼저 생기므로 `updated_at` 도 같이 늙힌다. */
    @Test
    fun `꼬리가 6분 전 token 이면 타임아웃으로 굳히고 부분 답을 남긴다`() {
        val (_, chatId, turnId) = fixtures.liveTurn()
        val sixMinutesAgo = ago(Duration.ofMinutes(6)).toEpochMilli()
        touchUpdatedAt(turnId, ago(Duration.ofMinutes(7)))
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
        val (_, _, turnId) = fixtures.liveTurn()
        streams.xaddAt(turnId, ago(Duration.ofMinutes(1)).toEpochMilli(), AgentChatFrames.token("안"))

        assertThat(service()).isZero()

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** 4 */
    @Test
    fun `키가 없고 updated_at 이 6분 전이면 타임아웃으로 굳히고 새 키에 turn_failed 를 쓴다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        touchUpdatedAt(turnId, ago(Duration.ofMinutes(6)))

        assertThat(service()).isEqualTo(1)

        assertThat(row(turnId).failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
        assertThat(streams.names(turnId)).containsExactly("turn_failed")
    }

    /** 4-1 — 굳힌 뒤에도 ai 는 모른 채 계속 쓴다. 취소 키가 그것을 멈춘다. */
    @Test
    fun `타임아웃으로 굳히면 취소 키를 세운다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        touchUpdatedAt(turnId, ago(Duration.ofMinutes(6)))

        assertThat(service()).isEqualTo(1)

        assertThat(streams.cancelRequested(turnId)).isTrue()
    }

    /** 5 */
    @Test
    fun `키가 없고 updated_at 이 1분 전이면 그대로 둔다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        touchUpdatedAt(turnId, ago(Duration.ofMinutes(1)))

        assertThat(service()).isZero()

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(streams.exists(turnId)).isFalse()
    }

    /** 6 — 사람을 기다리는 것은 정상이다. */
    @Test
    fun `승인 대기 턴은 카드가 6분 전이어도 안 본다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        streams.xaddAt(
            turnId,
            ago(Duration.ofMinutes(6)).toEpochMilli(),
            AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-w", "linear.create_issue"),
        )
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        assertThat(service()).isZero()

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    /** 6-1 — 승인 직후는 ai 가 첫 프레임을 쓰기 전이라 꼬리가 아직 옛 카드다. 재개 시각(`updated_at`)이 최근이면 산 턴이다. */
    @Test
    fun `6분 전 카드에 방금 승인해 재개한 턴은 그대로 둔다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        streams.xaddAt(
            turnId,
            ago(Duration.ofMinutes(6)).toEpochMilli(),
            AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-w", "linear.create_issue"),
        )
        assertThat(service()).isEqualTo(1)
        turnRepository.resumeFromApproval(turnId, Instant.now())

        // 굳힐 것이 없으니 승인 카드를 다시 세우려다 되돌리는 정산도 없다.
        LogCapture(ToolApprovals::class).use { logs ->
            assertThat(service()).isZero()
            assertThat(logs.lines("승인 카드 등록 건너뜀")).isEmpty()
        }

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** 6-2 — 재개 응답이 유실돼 카드는 대기로 남았는데 ai 는 끝까지 갔다. 그 답을 굳히는 손이 이것뿐이다. */
    @Test
    fun `승인 대기 턴의 꼬리가 message_end 면 굳힌다`() {
        val (_, chatId, turnId) = fixtures.liveTurn()
        streams.xadd(
            turnId,
            AgentChatFrames.toolCallStart("tc-w", "linear.create_issue"),
            AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-w", "linear.create_issue"),
        )
        assertThat(service()).isEqualTo(1)
        streams.xadd(
            turnId,
            AgentChatFrames.toolApprovalResolved(APPROVAL_ID, "APPROVED"),
            AgentChatFrames.toolCallResult("tc-w", "success"),
            AgentChatFrames.messageEnd("만들었습니다"),
        )

        assertThat(service()).isEqualTo(1)

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(contents(chatId, AgentChatMessageRole.ASSISTANT)).containsExactly("만들었습니다")
    }

    /** 7 */
    @Test
    fun `꼬리가 카드면 승인 대기로 굳히고 승인 행을 만든다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        streams.xadd(
            turnId,
            AgentChatFrames.toolCallStart("tc-w", "linear.create_issue", args = mapOf("title" to "배포")),
            AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-w", "linear.create_issue", "이슈 생성"),
        )

        assertThat(service()).isEqualTo(1)

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
        assertThat(toolApprovalStore.findByIdOrNull(APPROVAL_ID)?.status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    /** 8 — 한 턴의 실패가 tick 을 죽이면 나머지 턴이 영영 안 굳는다. */
    @Test
    fun `턴 셋 중 하나가 던져도 나머지 둘은 정산된다`() {
        val (_, _, broken) = fixtures.liveTurn()
        val (_, _, first) = fixtures.liveTurn()
        val (_, _, second) = fixtures.liveTurn()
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
        val (_, chatId, turnId) = fixtures.liveTurn()
        streams.xadd(turnId, AgentChatFrames.thinking("생각"), AgentChatFrames.messageEnd("답"))
        val tick = { service() }

        assertThat(runConcurrently(tick, tick).sumOf { it.getOrThrow() }).isEqualTo(1)
        assertThat(messageStore.findAll().filter { it.chatId == chatId }.map { it.role })
            .containsExactly(AgentChatMessageRole.USER, AgentChatMessageRole.THINKING, AgentChatMessageRole.ASSISTANT)
    }

    /** 10 — ai 도 같은 Valkey 에 쓰므로 진행은 이미 멈췄다. 못 굳히면 화면이 끝없이 돈다. */
    @Test
    fun `Valkey 가 죽었고 updated_at 이 6분 전이면 타임아웃으로 굳힌다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        touchUpdatedAt(turnId, ago(Duration.ofMinutes(6)))
        valkeyDown = true

        assertThat(downableWatchdog()).isEqualTo(1)

        val settled = row(turnId)
        assertThat(settled.status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(settled.failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
    }

    /** 11 */
    @Test
    fun `Valkey 가 죽었어도 updated_at 이 1분 전이면 그대로 둔다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        touchUpdatedAt(turnId, ago(Duration.ofMinutes(1)))
        valkeyDown = true

        assertThat(downableWatchdog()).isZero()

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** 12 — `updated_at` 은 프레임이 흘러도 안 바뀐다. 오래 도는 정상 턴이 한 tick 끊김에 굳으면 안 된다. */
    @Test
    fun `꼬리가 1분 전인 걸 본 뒤 Valkey 가 끊기면 updated_at 이 7분 전이어도 그대로 둔다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        touchUpdatedAt(turnId, ago(Duration.ofMinutes(7)))
        streams.xaddAt(turnId, ago(Duration.ofMinutes(1)).toEpochMilli(), AgentChatFrames.token("안"))
        assertThat(downableWatchdog()).isZero()
        valkeyDown = true

        assertThat(downableWatchdog()).isZero()

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** 13 — 멈춘 Valkey 는 부를 때마다 명령 타임아웃만큼 붙잡는다. 턴 수만큼 기다리면 tick 이 5분을 넘긴다. */
    @Test
    fun `Valkey 가 안 닿는 tick 에는 꼬리를 한 번만 읽고 스트림에 쓰지 않는다`() {
        val turns = List(3) { fixtures.liveTurn().turnId }
        turns.forEach { touchUpdatedAt(it, ago(Duration.ofMinutes(6))) }
        valkeyDown = true

        assertThat(downableWatchdog()).isEqualTo(3)

        verify(exactly = 1) { downableReader.tail(any()) }
        verify(exactly = 0) { downableWriter.append(any(), any(), any()) }
        verify(exactly = 0) { downableWriter.markCancelled(any()) }
    }

    private fun heartbeatWatchdog(now: Instant) = FailStaleAgentChatTurnsService(
        turnRepository,
        reader,
        writer,
        settleHandler,
        Clock.fixed(now, clock.zone),
        turnMetrics,
        AgentChatTurnWatchdogProperties(heartbeatEnabled = true),
    )

    @Test
    fun `실제 Valkey token 과 DB 지원 기록은 다른 watchdog 인스턴스에서도 생존을 확인한다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        val now = clock.instant()
        val token = "17c8a692-5d24-4a1d-a893-934889623e68"
        turnRepository.recordHeartbeatToken(turnId, token, row(turnId).updatedAt, now.minusSeconds(120))
        redis.opsForValue().set(AgentChatStreamKeys.heartbeatKey(turnId), token, Duration.ofSeconds(45))
        assertThat(redis.getExpire(AgentChatStreamKeys.heartbeatKey(turnId))).isBetween(1L, 45L)
        assertThat(heartbeatWatchdog(now)()).isZero()
        assertThat(heartbeatWatchdog(now)()).isZero()
        assertThat(row(turnId).heartbeatToken).isEqualTo(token)
        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        redis.delete(AgentChatStreamKeys.heartbeatKey(turnId))
        assertThat(heartbeatWatchdog(now)()).isEqualTo(1)
        assertThat(row(turnId).failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
        assertThat(heartbeatWatchdog(now)()).isZero()
    }

    @Test
    fun `승인 재개는 이전 실행 지원을 비우고 새 접수 token 만 인정한다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        val now = clock.instant()
        val old = "17c8a692-5d24-4a1d-a893-934889623e68"
        val current = "4eaa9020-4f62-4b1c-a5c9-fb83bdb72459"
        turnRepository.recordHeartbeatToken(turnId, old, row(turnId).updatedAt, now.minusSeconds(120))
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, now.minusSeconds(100))
        assertThat(heartbeatWatchdog(now)()).isZero()
        turnRepository.resumeFromApproval(turnId, now)
        assertThat(row(turnId).heartbeatToken).isNull()
        redis.opsForValue().set(AgentChatStreamKeys.heartbeatKey(turnId), old, Duration.ofSeconds(45))
        turnRepository.recordHeartbeatToken(turnId, current, row(turnId).updatedAt, now)
        assertThat(heartbeatWatchdog(now.plusSeconds(59))()).isZero()
        redis.opsForValue().set(AgentChatStreamKeys.heartbeatKey(turnId), current, Duration.ofSeconds(45))
        assertThat(heartbeatWatchdog(now.plusSeconds(61))()).isZero()
        assertThat(row(turnId).heartbeatToken).isEqualTo(current)
    }

    @Test
    fun `오래된 watchdog snapshot 은 승인 대기와 새 재개를 timeout 으로 덮어쓰지 못한다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        val now = clock.instant()
        val old = "17c8a692-5d24-4a1d-a893-934889623e68"
        val current = "4eaa9020-4f62-4b1c-a5c9-fb83bdb72459"
        turnRepository.recordHeartbeatToken(turnId, old, row(turnId).updatedAt, now.minusSeconds(120))
        val observed = row(turnId)
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, now)
        assertThat(
            turnRepository.settleTimeoutIfCurrent(turnId, observed.updatedAt, observed.heartbeatToken, now),
        ).isFalse()
        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
        assertThat(turnRepository.recordHeartbeatToken(turnId, current, row(turnId).updatedAt, now)).isFalse()
        turnRepository.resumeFromApproval(turnId, now)
        turnRepository.recordHeartbeatToken(turnId, current, row(turnId).updatedAt, now)
        assertThat(turnRepository.recordHeartbeatToken(turnId, old, observed.updatedAt, now.plusSeconds(1))).isFalse()
        assertThat(
            turnRepository.settleTimeoutIfCurrent(turnId, observed.updatedAt, observed.heartbeatToken, now),
        ).isFalse()
        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(row(turnId).heartbeatToken).isEqualTo(current)
    }

    companion object {
        private const val APPROVAL_ID = "0K9GVJT2C4AP1"
    }
}
