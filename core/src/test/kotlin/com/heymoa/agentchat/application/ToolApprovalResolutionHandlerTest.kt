package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Instant

private const val CHAT = "chat-1"
private const val APPROVAL = "approval-1"
private const val TURN = "turn-1"
private val DECISION = ToolApprovalDecision.APPROVED
private const val OWNER = "owner-1"

/**
 * 게이트 호출 **순서**를 본다. 판정 자체는 [ToolApprovalGateTest]. 멤버십 조회는 DB 라 순수 판정 밖에 있고,
 * 소유자 확인보다 앞서면 남의 승인으로 멤버십 여부가 새고, 뒤처지면 빠진 사람이 승인을 누른다.
 */
class ToolApprovalResolutionHandlerTest :
    DescribeSpec({
        val toolApprovalRepository = mockk<ToolApprovalRepository>()
        val access = mockk<AgentChatAccessHandler>()
        val turnRepository = mockk<AgentChatTurnRepository>()
        val messageRepository = mockk<AgentChatMessageRepository>()
        val chatRepository = mockk<AgentChatRepository>()
        val handler = ToolApprovalResolutionHandler(
            toolApprovalRepository,
            access,
            chatRepository,
            turnRepository,
            messageRepository,
            Clock.systemUTC(),
            mockk(relaxed = true),
        )

        fun approval(turnId: String? = TURN) =
            ToolApproval.create(APPROVAL, CHAT, turnId, OWNER, "linear.create_issue", null, null)

        fun liveTurn(id: String): AgentChatTurn = mockk { every { this@mockk.id } returns id }

        beforeEach {
            io.mockk.clearAllMocks()
            every { chatRepository.lockForKeyShare(CHAT) } returns true
            every { toolApprovalRepository.findById(APPROVAL) } returns approval()
            every { access.requireOwnedChatWithCurrentMembership(OWNER, CHAT) } returns
                mockk<AgentChat> { every { workspaceId } returns "ws-1" }
            every { turnRepository.findLiveByChatId(CHAT) } returns liveTurn(TURN)
            every { toolApprovalRepository.claimForResolution(APPROVAL, DECISION) } returns true
            every { turnRepository.resumeFromApproval(TURN, any()) } returns true
            every { messageRepository.findUserMessageByTurnId(TURN) } returns
                mockk<AgentChatMessage> {
                    every { content } returns "질문"
                    every { scope } returns null
                    every { noteStates } returns null
                    every { createdAt } returns Instant.parse("2026-10-06T00:00:00Z")
                }
        }

        describe("승인 검증과 claim") {
            it("게이트를 다 통과하면 claim 하고 턴을 되돌린다") {
                val claimed = handler.validateAndClaim(OWNER, CHAT, APPROVAL, DECISION)

                claimed.turnId shouldBe TURN
                claimed.workspaceId shouldBe "ws-1"
                claimed.message shouldBe "질문"
                verify(exactly = 1) { toolApprovalRepository.claimForResolution(APPROVAL, DECISION) }
                verify(exactly = 1) { turnRepository.resumeFromApproval(TURN, any()) }
            }

            it("승인이 없으면 404 이고 멤버십도 도는 턴도 보지 않는다") {
                every { toolApprovalRepository.findById(APPROVAL) } returns null

                shouldThrow<ApprovalNotFoundException> {
                    handler.validateAndClaim("stranger", CHAT, APPROVAL, DECISION)
                }

                verify(exactly = 0) { access.requireOwnedChatWithCurrentMembership(any(), any()) }
                verify(exactly = 0) { turnRepository.findLiveByChatId(any()) }
                verify(exactly = 0) { toolApprovalRepository.claimForResolution(any(), any()) }
            }

            it("소유자가 다르면 403 이고 멤버십을 부르지 않는다") {
                shouldThrow<NotApprovalOwnerException> {
                    handler.validateAndClaim("stranger", CHAT, APPROVAL, DECISION)
                }

                verify(exactly = 0) { access.requireOwnedChatWithCurrentMembership(any(), any()) }
                verify(exactly = 0) { turnRepository.findLiveByChatId(any()) }
            }

            it("멤버십이 거절하면 그 예외가 그대로 나가고 도는 턴을 보지 않는다") {
                every { access.requireOwnedChatWithCurrentMembership(OWNER, CHAT) } throws WorkspaceNotFoundException()

                shouldThrow<WorkspaceNotFoundException> { handler.validateAndClaim(OWNER, CHAT, APPROVAL, DECISION) }

                verify(exactly = 0) { turnRepository.findLiveByChatId(any()) }
                verify(exactly = 0) { toolApprovalRepository.claimForResolution(any(), any()) }
            }

            it("승인에 턴이 없으면 404 이고 도는 턴을 조회하지 않는다") {
                every { toolApprovalRepository.findById(APPROVAL) } returns approval(turnId = null)

                shouldThrow<ApprovalNotFoundException> { handler.validateAndClaim(OWNER, CHAT, APPROVAL, DECISION) }

                verify(exactly = 1) { access.requireOwnedChatWithCurrentMembership(OWNER, CHAT) }
                verify(exactly = 0) { turnRepository.findLiveByChatId(any()) }
                verify(exactly = 0) { toolApprovalRepository.claimForResolution(any(), any()) }
            }

            it("도는 턴이 다르면 404 이고 claim 하지 않는다") {
                every { turnRepository.findLiveByChatId(CHAT) } returns liveTurn("turn-2")

                shouldThrow<ApprovalNotFoundException> { handler.validateAndClaim(OWNER, CHAT, APPROVAL, DECISION) }

                verify(exactly = 0) { toolApprovalRepository.claimForResolution(any(), any()) }
            }

            it("claim 이 0행이면 404 이고 턴을 되돌리지 않는다") {
                every { toolApprovalRepository.claimForResolution(APPROVAL, DECISION) } returns false

                shouldThrow<ApprovalNotFoundException> { handler.validateAndClaim(OWNER, CHAT, APPROVAL, DECISION) }

                verify(exactly = 0) { turnRepository.resumeFromApproval(any(), any()) }
            }
        }
    })
