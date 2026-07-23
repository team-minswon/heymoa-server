package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

class ToolApprovalTest :
    DescribeSpec({
        val approvalId = "approval-abc-123"
        val chatId = "0HZX2K7M9Q4AB"
        val userId = "0HZX2K7M9Q4AC"
        val tool = "send_email"

        describe("create는") {
            it("PENDING 상태로 생성된다") {
                val approval = ToolApproval.create(approvalId, chatId, userId, tool, "메일 발송")

                approval.id shouldBe approvalId
                approval.chatId shouldBe chatId
                approval.requestedByUserId shouldBe userId
                approval.tool shouldBe tool
                approval.summary shouldBe "메일 발송"
                approval.status shouldBe ToolApprovalStatus.PENDING
                approval.resolvedAt shouldBe null
            }

            it("summary 없이 생성할 수 있다") {
                val approval = ToolApproval.create(approvalId, chatId, userId, tool, null)
                approval.summary shouldBe null
            }

            it("빈 approvalId를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create("", chatId, userId, tool, null)
                }
            }

            it("64자를 초과하는 approvalId를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create("a".repeat(65), chatId, userId, tool, null)
                }
            }

            it("13자리가 아닌 chatId를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create(approvalId, "short", userId, tool, null)
                }
            }

            it("13자리가 아닌 requestedByUserId를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create(approvalId, chatId, "short", tool, null)
                }
            }

            it("빈 tool을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create(approvalId, chatId, userId, "  ", null)
                }
            }
        }

        describe("resolve는") {
            it("PENDING을 APPROVED로 전이하고 resolvedAt을 기록한다") {
                val approval = ToolApproval.create(approvalId, chatId, userId, tool, null)

                approval.resolve(ToolApprovalStatus.APPROVED)

                approval.status shouldBe ToolApprovalStatus.APPROVED
                approval.resolvedAt.shouldNotBeNull()
            }

            it("PENDING을 REJECTED로 전이한다") {
                val approval = ToolApproval.create(approvalId, chatId, userId, tool, null)

                approval.resolve(ToolApprovalStatus.REJECTED)

                approval.status shouldBe ToolApprovalStatus.REJECTED
                approval.resolvedAt.shouldNotBeNull()
            }

            it("이미 확정된 승인을 다시 resolve하면 IllegalStateException을 던진다") {
                val approval = ToolApproval.create(approvalId, chatId, userId, tool, null)
                approval.resolve(ToolApprovalStatus.APPROVED)

                shouldThrow<IllegalStateException> {
                    approval.resolve(ToolApprovalStatus.REJECTED)
                }
            }

            it("PENDING/REJECTED/EXPIRED가 아닌 decision(자기자신)을 넣어도 IllegalStateException을 던진다") {
                val approval = ToolApproval.create(approvalId, chatId, userId, tool, null)

                shouldThrow<IllegalStateException> {
                    approval.resolve(ToolApprovalStatus.PENDING)
                }
                shouldThrow<IllegalStateException> {
                    approval.resolve(ToolApprovalStatus.EXPIRED)
                }
                approval.status shouldBe ToolApprovalStatus.PENDING
            }

            it("만료된 승인을 resolve하면 IllegalStateException을 던진다") {
                val approval = ToolApproval.create(approvalId, chatId, userId, tool, null)
                approval.expire()

                shouldThrow<IllegalStateException> {
                    approval.resolve(ToolApprovalStatus.APPROVED)
                }
            }
        }

        describe("expire는") {
            it("PENDING이면 EXPIRED로 전이하고 resolvedAt을 기록한다") {
                val approval = ToolApproval.create(approvalId, chatId, userId, tool, null)

                approval.expire()

                approval.status shouldBe ToolApprovalStatus.EXPIRED
                approval.resolvedAt.shouldNotBeNull()
            }

            it("이미 확정된 승인은 상태를 바꾸지 않는다(no-op)") {
                val approval = ToolApproval.create(approvalId, chatId, userId, tool, null)
                approval.resolve(ToolApprovalStatus.APPROVED)
                val resolvedAt = approval.resolvedAt

                approval.expire()

                approval.status shouldBe ToolApprovalStatus.APPROVED
                approval.resolvedAt shouldBe resolvedAt
            }
        }
    })
