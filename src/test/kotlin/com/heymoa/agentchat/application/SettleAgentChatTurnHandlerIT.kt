package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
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
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 정산 하나가 스트림을 **한 번 읽어** 행을 만들고 턴을 굳힌다. 부르는 곳이 셋(리더·중지·워치독)이라
 * 여기서 지키는 것은 「누가 몇 번 불러도 행 한 벌」이다.
 */
class SettleAgentChatTurnHandlerIT(
    private val handler: SettleAgentChatTurnHandler,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val messageJpaRepository: AgentChatMessageJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val streams: TurnStreams,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private data class Turn(val f: MemberWithNote, val chatId: String, val turnId: String)

    private fun turn(): Turn {
        val f = fixtures.memberWithNote()
        val chatId =
            requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)
        return Turn(f, chatId, startHandler.start(f.userId, chatId, "질문", emptyList()).turnId)
    }

    private fun status(turnId: String) = requireNotNull(turnRepository.findById(turnId))

    private fun rows(chatId: String): List<AgentChatMessage> = messageJpaRepository.findAll()
        .filter { it.chatId == chatId }
        .sortedWith(compareBy({ it.createdAt }, { it.id }))

    private fun rows(chatId: String, role: AgentChatMessageRole) = rows(chatId).filter { it.role == role }

    /** 1 */
    @Test
    fun `꼬리가 message_end 면 COMPLETED 로 굳히고 답·생각·도구 행을 만든다`() {
        val t = turn()
        streams.xadd(
            t.turnId,
            AgentChatFrames.messageStart(),
            AgentChatFrames.thinking("먼저 회의록을 봅니다."),
            AgentChatFrames.toolCallStart(
                "tc-1",
                "notes.read",
                summary = "회의록 읽기",
                target = mapOf(
                    "kind" to "note",
                    "id" to t.f.noteId,
                ),
            ),
            AgentChatFrames.toolCallResult("tc-1", "success"),
            AgentChatFrames.thinking("정리합니다."),
            AgentChatFrames.token("안녕"),
            AgentChatFrames.messageEnd("안녕하세요", refs = listOf("note" to t.f.noteId)),
        )

        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.COMPLETED)
        val assistant = rows(t.chatId, AgentChatMessageRole.ASSISTANT).single()
        assertThat(assistant.content).isEqualTo("안녕하세요")
        assertThat(assistant.refs).containsExactly(ScopeRef(ScopeRefKind.NOTE, t.f.noteId))
        assertThat(rows(t.chatId, AgentChatMessageRole.THINKING).map { it.content })
            .containsExactly("먼저 회의록을 봅니다.", "정리합니다.")
        val tool = rows(t.chatId, AgentChatMessageRole.TOOL).single()
        assertThat(tool.toolName).isEqualTo("notes.read")
        assertThat(tool.content).isEqualTo("회의록 읽기")
        assertThat(tool.refs).containsExactly(ScopeRef(ScopeRefKind.NOTE, t.f.noteId))
        assertThat(rows(t.chatId).map { it.turnId }).containsOnly(t.turnId)
    }

    /** 2 */
    @Test
    fun `같은 스트림에 두 번 부르면 둘째는 false 이고 행이 안 는다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.thinking("생각"), AgentChatFrames.messageEnd("답"))
        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()
        val before = rows(t.chatId).size

        assertThat(handler.settle(t.chatId, t.turnId)).isFalse()

        assertThat(rows(t.chatId)).hasSize(before)
    }

    /** 3 */
    @Test
    fun `동시에 둘이 정산해도 한쪽만 true 이고 행 한 벌이다`() {
        val t = turn()
        streams.xadd(
            t.turnId,
            AgentChatFrames.thinking("생각"),
            AgentChatFrames.token("안"),
            AgentChatFrames.messageEnd("답"),
        )
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map {
                pool.submit(
                    Callable {
                        gate.await()
                        handler.settle(t.chatId, t.turnId)
                    },
                )
            }
            gate.countDown()
            assertThat(results.map { it.get(20, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(true, false)
        } finally {
            pool.shutdownNow()
        }
        assertThat(rows(t.chatId).map { it.role }).containsExactly(
            AgentChatMessageRole.USER,
            AgentChatMessageRole.THINKING,
            AgentChatMessageRole.ASSISTANT,
        )
    }

    /** 4 */
    @Test
    fun `꼬리가 token 이고 강제가 없으면 아무것도 안 한다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.token("안"))

        assertThat(handler.settle(t.chatId, t.turnId)).isFalse()

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(rows(t.chatId).map { it.role }).containsExactly(AgentChatMessageRole.USER)
    }

    /** 5 */
    @Test
    fun `취소로 굳히면 델타를 이어 붙인 부분 답이 남고 꼬리에 turn_cancelled 가 온다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.token("안"), AgentChatFrames.token("녕"), AgentChatFrames.token("하"))

        assertThat(handler.settle(t.chatId, t.turnId, Forced.Cancelled)).isTrue()

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.CANCELLED)
        val assistant = rows(t.chatId, AgentChatMessageRole.ASSISTANT).single()
        assertThat(assistant.content).isEqualTo("안녕하")
        assertThat(assistant.refs).isNull()
        assertThat(streams.last(t.turnId)).isEqualTo(AgentChatFrames.turnCancelled(t.turnId))
    }

    /** 6 */
    @Test
    fun `취소인데 token 이 없으면 답 행이 없다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.messageStart(), AgentChatFrames.thinking("생각"))

        assertThat(handler.settle(t.chatId, t.turnId, Forced.Cancelled)).isTrue()

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.CANCELLED)
        assertThat(rows(t.chatId, AgentChatMessageRole.ASSISTANT)).isEmpty()
    }

    /** 7 */
    @Test
    fun `꼬리가 error 면 UPSTREAM_ERROR 로 굳히고 부분 답을 남기며 turn_failed 를 쓴다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.token("부분"), AgentChatFrames.error())

        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()

        val row = status(t.turnId)
        assertThat(row.status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(row.failureCode).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
        assertThat(rows(t.chatId, AgentChatMessageRole.ASSISTANT).single().content).isEqualTo("부분")
        val tail = requireNotNull(streams.last(t.turnId))
        assertThat(tail.name).isEqualTo("turn_failed")
        assertThat(tail.data)
            .contains("\"turnId\":\"${t.turnId}\"")
            .contains("\"code\":\"UPSTREAM_ERROR\"")
            .contains("\"retryable\":${TurnFailureCode.UPSTREAM_ERROR.retryable}")
    }

    /** 8 */
    @Test
    fun `message_end 의 content 가 공백이면 실패로 굳힌다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.token("안"), AgentChatFrames.messageEnd("   "))

        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()

        val row = status(t.turnId)
        assertThat(row.status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(row.failureCode).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
        assertThat(streams.last(t.turnId)?.name).isEqualTo("turn_failed")
    }

    /** 9 */
    @Test
    fun `꼬리가 카드면 WAITING_APPROVAL 로 굳히고 승인 행과 카드까지의 생각 행을 만든다`() {
        val t = turn()
        streams.xadd(t.turnId, *firstSegment(t))

        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
        val approval = requireNotNull(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID))
        assertThat(approval.status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(approval.turnId).isEqualTo(t.turnId)
        assertThat(approval.args).contains("배포 게이트")
        assertThat(rows(t.chatId, AgentChatMessageRole.THINKING).map { it.content }).containsExactly("이슈를 만듭니다.")
        assertThat(rows(t.chatId, AgentChatMessageRole.ASSISTANT)).isEmpty()
        assertThat(streams.last(t.turnId)?.name).isEqualTo("tool_approval_request")
    }

    /** 10 */
    @Test
    fun `재개 프레임을 붙여 다시 정산하면 카드 뒤 구간만 행이 되고 결과의 도구는 첫 구간 것이다`() {
        val t = turn()
        streams.xadd(t.turnId, *firstSegment(t))
        handler.settle(t.chatId, t.turnId)
        turnRepository.resumeFromApproval(t.turnId, Instant.now())
        streams.xadd(
            t.turnId,
            AgentChatFrames.toolApprovalResolved(APPROVAL_ID, "APPROVED"),
            AgentChatFrames.toolCallResult("tc-w", "success", url = "https://linear.app/i/APP-1", summary = "APP-1 생성"),
            AgentChatFrames.token("만들었"),
            AgentChatFrames.messageEnd("만들었습니다"),
        )

        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID)).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(rows(t.chatId, AgentChatMessageRole.THINKING)).hasSize(1)
        val tools = rows(t.chatId, AgentChatMessageRole.TOOL)
        assertThat(
            tools.map {
                it.toolDecision to it.toolStatus
            },
        ).containsExactly("APPROVED" to null, null to "success")
        assertThat(tools.map { it.toolName }).containsOnly("linear.create_issue")
        assertThat(tools[1].toolUrl).isEqualTo("https://linear.app/i/APP-1")
        assertThat(rows(t.chatId, AgentChatMessageRole.ASSISTANT).single().content).isEqualTo("만들었습니다")
    }

    /** 10-1 */
    @Test
    fun `같은 승인의 확정이 두 번 와도 행은 한 번만 만든다`() {
        val t = turn()
        streams.xadd(t.turnId, *firstSegment(t))
        handler.settle(t.chatId, t.turnId)
        turnRepository.resumeFromApproval(t.turnId, Instant.now())
        // ai 가 확정 프레임을 쓴 뒤 재개 응답이 유실되면 claim 이 풀리고 사용자가 다시 누른다.
        streams.xadd(
            t.turnId,
            AgentChatFrames.toolApprovalResolved(APPROVAL_ID, "APPROVED"),
            AgentChatFrames.toolApprovalResolved(APPROVAL_ID, "APPROVED"),
            AgentChatFrames.messageEnd("만들었습니다"),
        )

        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()

        assertThat(rows(t.chatId, AgentChatMessageRole.TOOL).map { it.toolDecision }).containsExactly("APPROVED")
    }

    /** 11 */
    @Test
    fun `승인이 둘이면 카드마다 WAITING 이고 마지막이 COMPLETED 이며 각 구간의 행이 한 번씩이다`() {
        val t = turn()
        streams.xadd(t.turnId, *firstSegment(t))
        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()
        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)

        turnRepository.resumeFromApproval(t.turnId, Instant.now())
        streams.xadd(
            t.turnId,
            AgentChatFrames.toolApprovalResolved(APPROVAL_ID, "APPROVED"),
            AgentChatFrames.toolCallResult("tc-w", "success", summary = "APP-1 생성"),
            AgentChatFrames.thinking("하나 더 만듭니다."),
            AgentChatFrames.toolCallStart("tc-w2", "linear.create_issue", args = mapOf("title" to "둘째")),
            AgentChatFrames.toolApprovalRequest(APPROVAL_ID_2, "tc-w2", "linear.create_issue", "둘째 이슈"),
        )
        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()
        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
        assertThat(
            toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID_2)?.status,
        ).isEqualTo(ToolApprovalStatus.PENDING)

        turnRepository.resumeFromApproval(t.turnId, Instant.now())
        streams.xadd(
            t.turnId,
            AgentChatFrames.toolApprovalResolved(APPROVAL_ID_2, "REJECTED"),
            AgentChatFrames.token("하나만"),
            AgentChatFrames.messageEnd("하나만 만들었습니다"),
        )
        assertThat(handler.settle(t.chatId, t.turnId)).isTrue()

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(rows(t.chatId, AgentChatMessageRole.THINKING).map { it.content })
            .containsExactly("이슈를 만듭니다.", "하나 더 만듭니다.")
        assertThat(rows(t.chatId, AgentChatMessageRole.TOOL).map { it.toolDecision to it.toolStatus })
            .containsExactly("APPROVED" to null, null to "success", "REJECTED" to null)
        assertThat(rows(t.chatId, AgentChatMessageRole.ASSISTANT)).hasSize(1)
    }

    /** 12 */
    @Test
    fun `카드에 approvalId 가 없으면 등록이 실패하고 턴은 그대로다`() {
        val t = turn()
        streams.xadd(
            t.turnId,
            AgentChatFrames.thinking("생각"),
            AgentChatFrames.toolApprovalRequest(null, "tc-w", "linear.create_issue"),
        )

        assertThat(handler.settle(t.chatId, t.turnId)).isFalse()

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(toolApprovalJpaRepository.count()).isZero()
        assertThat(rows(t.chatId).map { it.role }).containsExactly(AgentChatMessageRole.USER)
    }

    /** 13 */
    @Test
    fun `이미 CANCELLED 인 턴에 message_end 가 와도 답을 안 쓴다`() {
        val t = turn()
        streams.xadd(t.turnId, AgentChatFrames.token("안"))
        handler.settle(t.chatId, t.turnId, Forced.Cancelled)
        streams.xadd(t.turnId, AgentChatFrames.token("녕"), AgentChatFrames.messageEnd("안녕"))

        assertThat(handler.settle(t.chatId, t.turnId)).isFalse()

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.CANCELLED)
        assertThat(rows(t.chatId, AgentChatMessageRole.ASSISTANT).map { it.content }).containsExactly("안")
    }

    /**
     * 14 — 행 쓰기가 던지면 통째로 롤백된다. 도구 이름이 컬럼(100자)을 넘어 **DB 가 거절하는**
     * 것으로 실제 실패를 만든다.
     */
    @Test
    fun `정산 트랜잭션 안에서 행 쓰기가 던지면 롤백되고 turn_failed 도 없다`() {
        val t = turn()
        val tooLong = "x".repeat(101)
        streams.xadd(
            t.turnId,
            AgentChatFrames.thinking("생각"),
            AgentChatFrames.toolCallStart("tc-1", tooLong),
            AgentChatFrames.toolCallResult("tc-1", "success"),
            AgentChatFrames.error(),
        )

        assertThatThrownBy { handler.settle(t.chatId, t.turnId) }.isInstanceOf(Exception::class.java)

        assertThat(status(t.turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(rows(t.chatId).map { it.role }).containsExactly(AgentChatMessageRole.USER)
        assertThat(streams.names(t.turnId)).doesNotContain("turn_failed")
    }

    /** 15 */
    @Test
    fun `키가 없어도 강제 실패는 굳히고 turn_failed 로 키가 생긴다`() {
        val t = turn()

        assertThat(handler.settle(t.chatId, t.turnId, Forced.Failed(TurnFailureCode.TURN_TIMEOUT))).isTrue()

        val row = status(t.turnId)
        assertThat(row.status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(row.failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
        assertThat(rows(t.chatId).map { it.role }).containsExactly(AgentChatMessageRole.USER)
        assertThat(streams.names(t.turnId)).containsExactly("turn_failed")
    }

    private fun firstSegment(t: Turn) = arrayOf(
        AgentChatFrames.messageStart(),
        AgentChatFrames.thinking("이슈를 만듭니다."),
        AgentChatFrames.toolCallStart("tc-w", "linear.create_issue", args = mapOf("title" to "배포 게이트")),
        AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-w", "linear.create_issue", "Linear 이슈 생성"),
    )

    companion object {
        private const val APPROVAL_ID = "0K9GVJT2C4AP1"
        private const val APPROVAL_ID_2 = "0K9GVJT2C4AP2"
    }
}
