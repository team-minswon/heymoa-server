package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.ToolApprovalGate.TurnVerdict
import com.heymoa.agentchat.application.ToolApprovalGate.Verdict
import com.heymoa.agentchat.domain.ToolApproval
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

private const val CHAT = "chat-1"
private const val OWNER = "owner-1"
private const val STRANGER = "stranger-1"

private fun approval(chatId: String = CHAT, requestedBy: String = OWNER, resolved: Boolean = false): ToolApproval =
    ToolApproval.create("approval-1", chatId, "turn-1", requestedBy, "linear.create_issue", null, null).also {
        if (resolved) it.resolve(com.heymoa.agentchat.domain.ToolApprovalStatus.APPROVED, Instant.EPOCH)
    }

class ToolApprovalGateTest :
    DescribeSpec({
        describe("승인 검증") {
            it("있고 이 대화 것이고 아직 안 눌렸고 부른 사람이면 통과한다") {
                ToolApprovalGate.checkApproval(approval(), CHAT, OWNER) shouldBe Verdict.OK
            }

            // 404 가 403 보다 먼저다 — 없는 승인에 403 을 주면 존재가 새어 나간다.
            it("승인이 없으면 소유자가 달라도 404 다") {
                ToolApprovalGate.checkApproval(null, CHAT, STRANGER) shouldBe Verdict.NOT_FOUND
            }

            it("다른 대화의 승인이면 소유자가 달라도 404 다") {
                ToolApprovalGate.checkApproval(approval(chatId = "chat-2"), CHAT, STRANGER) shouldBe Verdict.NOT_FOUND
            }

            it("이미 눌린 승인이면 소유자가 달라도 404 다") {
                ToolApprovalGate.checkApproval(approval(resolved = true), CHAT, STRANGER) shouldBe Verdict.NOT_FOUND
            }

            it("이미 눌린 승인은 소유자여도 404 다") {
                ToolApprovalGate.checkApproval(approval(resolved = true), CHAT, OWNER) shouldBe Verdict.NOT_FOUND
            }

            it("다 통과하고 소유자만 다르면 403 이다") {
                ToolApprovalGate.checkApproval(approval(), CHAT, STRANGER) shouldBe Verdict.NOT_OWNER
            }
        }

        describe("턴 검증") {
            it("승인의 턴이 지금 도는 턴이면 그 턴으로 통과한다") {
                ToolApprovalGate.checkTurn("turn-1", "turn-1") shouldBe TurnVerdict.Live("turn-1")
            }

            it("승인에 턴이 없으면 도는 턴이 없어도 되돌아갈 자리가 없다") {
                ToolApprovalGate.checkTurn(null, null) shouldBe TurnVerdict.NoTurn
                ToolApprovalGate.checkTurn(null, "turn-1") shouldBe TurnVerdict.NoTurn
            }

            it("도는 턴이 없으면 지금 턴의 승인이 아니다") {
                ToolApprovalGate.checkTurn("turn-1", null) shouldBe TurnVerdict.NotLive
            }

            it("도는 턴이 다르면 지금 턴의 승인이 아니다") {
                ToolApprovalGate.checkTurn("turn-1", "turn-2") shouldBe TurnVerdict.NotLive
            }
        }
    })
