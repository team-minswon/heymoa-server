package com.heymoa.agentchat.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.shared.application.Traffic
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

private const val APPROVAL_ID = "0K9GVJT2C4AP1"

class ToolApprovalsTest :
    DescribeSpec({
        val repository = mockk<ToolApprovalRepository>()
        val metrics = mockk<AgentChatMetrics>(relaxed = true)
        val now = Instant.parse("2026-10-01T00:00:10Z")
        val toolApprovals = ToolApprovals(repository, metrics, Clock.fixed(now, ZoneOffset.UTC))

        beforeEach { io.mockk.clearMocks(repository, metrics, answers = true, recordedCalls = true) }

        fun card(
            approvalId: String? = APPROVAL_ID,
            tool: String? = "linear.create_issue",
            toolCallId: String? = "tc-1",
        ) = AgentChatEvent.ApprovalRequest(
            StreamFrame("1-0", "tool_approval_request", "{}"),
            approvalId,
            toolCallId,
            tool,
            "요약",
        )

        fun register(card: AgentChatEvent.ApprovalRequest, context: ToolContext = ToolContext.EMPTY) =
            toolApprovals.register("chat", "turn", "user", card, context)

        describe("register 는") {
            it("approvalId 가 없으면 저장소를 부르지 않고 null 을 돌려준다") {
                register(card(approvalId = null)) shouldBe null
                verify(exactly = 0) { repository.insertIfAbsent(any()) }
            }

            it("tool 이 없으면 저장소를 부르지 않고 null 을 돌려준다") {
                register(card(tool = null)) shouldBe null
                verify(exactly = 0) { repository.insertIfAbsent(any()) }
            }

            it("도구 이름이 계약을 벗어나면 저장소를 부르지 않고 null 을 돌려준다") {
                register(card(tool = " ")) shouldBe null
                register(card(tool = "t".repeat(101))) shouldBe null
                verify(exactly = 0) { repository.insertIfAbsent(any()) }
            }

            it("계약을 벗어난 값은 WARN 한 줄로 남기되 스택과 값은 싣지 않는다") {
                val logger = LoggerFactory.getLogger(ToolApprovals::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)
                try {
                    register(card(tool = "secret-tool-name-" + "t".repeat(101))) shouldBe null
                } finally {
                    logger.detachAppender(appender)
                }

                val event = appender.list.single()
                event.level shouldBe Level.WARN
                event.throwableProxy shouldBe null
                event.formattedMessage shouldContain "exception=IllegalArgumentException"
                event.formattedMessage shouldNotContain "secret-tool-name"
            }

            it("새로 저장했으면 approvalId 를 돌려준다") {
                every { repository.insertIfAbsent(any()) } returns true
                register(card()) shouldBe APPROVAL_ID
            }

            it("이미 있어 저장하지 못했으면 null 을 돌려주고 예상된 건너뜀으로 INFO 에 남긴다") {
                every { repository.insertIfAbsent(any()) } returns false
                val logger = LoggerFactory.getLogger(ToolApprovals::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)
                try {
                    register(card()) shouldBe null
                } finally {
                    logger.detachAppender(appender)
                }

                val event = appender.list.single()
                event.level shouldBe Level.INFO
                event.formattedMessage shouldContain "승인 카드 등록 건너뜀"
                event.formattedMessage shouldContain "reason=not_inserted"
            }

            it("toolCallId 로 찾은 인자를 승인에 싣는다") {
                val saved = slot<ToolApproval>()
                every { repository.insertIfAbsent(capture(saved)) } returns true
                val context = ToolContext.EMPTY.copy(args = mapOf("tc-1" to """{"title":"x"}"""))

                register(card(), context)

                saved.captured.args shouldBe """{"title":"x"}"""
                saved.captured.id shouldBe APPROVAL_ID
                saved.captured.tool shouldBe "linear.create_issue"
            }

            it("toolCallId 가 없거나 모르는 값이면 인자 없이 저장한다") {
                val saved = mutableListOf<ToolApproval>()
                every { repository.insertIfAbsent(capture(saved)) } returns true
                val context = ToolContext.EMPTY.copy(args = mapOf("tc-1" to "{}"))

                register(card(toolCallId = null), context)
                register(card(toolCallId = "tc-9"), context)

                saved.map { it.args } shouldBe listOf(null, null)
            }
        }

        describe("isStanding 은") {
            it("등록된 승인의 카드면 true 다") {
                every { repository.findById(APPROVAL_ID) } returns
                    ToolApproval.create(APPROVAL_ID, "chat", "turn", "user", "linear.create_issue", null, null)
                toolApprovals.isStanding(card()) shouldBe true
            }
            it("아직 등록 전이면 false 다") {
                every { repository.findById(APPROVAL_ID) } returns null
                toolApprovals.isStanding(card()) shouldBe false
            }
            it("카드가 아니거나 approvalId 가 없으면 저장소를 부르지 않고 false 다") {
                toolApprovals.isStanding(null) shouldBe false
                toolApprovals.isStanding(card(approvalId = null)) shouldBe false
                verify(exactly = 0) { repository.findById(any()) }
            }
        }

        describe("resolve 는") {
            fun toolRow(resolves: TurnRow.Resolution?) =
                TurnRow.Tool("c", "linear.create_issue", null, null, null, null, now, resolves)

            fun pending(): ToolApproval =
                ToolApproval.create(APPROVAL_ID, "chat", "turn", "user", "linear.create_issue", null, null)

            it("확정할 승인이 없는 행은 건너뛴다") {
                toolApprovals.resolve(
                    listOf(TurnRow.Assistant("a", emptyList(), now), toolRow(resolves = null)),
                    Traffic.USER,
                )
                verify(exactly = 0) { repository.findById(any()) }
                verify(exactly = 0) { metrics.approvalResolved(any(), any(), any()) }
            }

            it("저장소에 없는 승인은 건너뛴다") {
                every { repository.findById(APPROVAL_ID) } returns null
                toolApprovals.resolve(
                    listOf(toolRow(TurnRow.Resolution(APPROVAL_ID, ToolApprovalStatus.APPROVED))),
                    Traffic.USER,
                )
                verify(exactly = 0) { metrics.approvalResolved(any(), any(), any()) }
            }

            it("이미 확정된 승인은 다시 확정하지 않는다") {
                val approval = pending().apply { resolve(ToolApprovalStatus.REJECTED, now) }
                every { repository.findById(APPROVAL_ID) } returns approval
                toolApprovals.resolve(
                    listOf(toolRow(TurnRow.Resolution(APPROVAL_ID, ToolApprovalStatus.APPROVED))),
                    Traffic.USER,
                )
                approval.status shouldBe ToolApprovalStatus.REJECTED
                verify(exactly = 0) { metrics.approvalResolved(any(), any(), any()) }
            }

            it("대기 중인 승인을 확정하고 만든 시각부터 확정까지의 대기 시간을 잰다") {
                val created = now.minusSeconds(30)
                val approval = ToolApproval.restore(
                    APPROVAL_ID,
                    "chat",
                    "turn",
                    "user",
                    "linear.create_issue",
                    null,
                    null,
                    ToolApprovalStatus.PENDING,
                    null,
                    null,
                    null,
                    created,
                    created,
                )
                every { repository.findById(APPROVAL_ID) } returns approval
                every { repository.save(any()) } answers { firstArg() }
                toolApprovals.resolve(
                    listOf(toolRow(TurnRow.Resolution(APPROVAL_ID, ToolApprovalStatus.APPROVED))),
                    Traffic.USER,
                )
                approval.status shouldBe ToolApprovalStatus.APPROVED
                verify(exactly = 1) {
                    metrics.approvalResolved(
                        ToolApprovalStatus.APPROVED,
                        Duration.ofSeconds(30),
                        Traffic.USER,
                    )
                }
            }
        }
    })
