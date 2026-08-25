package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

class ToolApprovalTest :
    DescribeSpec({
        val turnId = "0K9GVJT2C4TRN"
        val approvalId = "0HZX2K7M9Q4AA"
        val chatId = "0HZX2K7M9Q4AB"
        val userId = "0HZX2K7M9Q4AC"
        val tool = "send_email"

        describe("create는") {
            it("PENDING 상태로 생성된다") {
                val approval = ToolApproval.create(approvalId, chatId, turnId, userId, tool, "메일 발송", null)

                approval.id shouldBe approvalId
                approval.chatId shouldBe chatId
                approval.requestedByUserId shouldBe userId
                approval.tool shouldBe tool
                approval.summary shouldBe "메일 발송"
                approval.status shouldBe ToolApprovalStatus.PENDING
                approval.resolvedAt shouldBe null
            }

            it("summary 없이 생성할 수 있다") {
                val approval = ToolApproval.create(approvalId, chatId, turnId, userId, tool, null, null)
                approval.summary shouldBe null
            }

            it("13자리가 아닌 approvalId를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create("", chatId, turnId, userId, tool, null, null)
                }
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create("ap-9f1c2b", chatId, turnId, userId, tool, null, null)
                }
            }

            it("13자리가 아닌 chatId를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create(approvalId, "short", turnId, userId, tool, null, null)
                }
            }

            it("13자리가 아닌 requestedByUserId를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create(approvalId, chatId, turnId, "short", tool, null, null)
                }
            }

            it("빈 tool을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolApproval.create(approvalId, chatId, turnId, userId, "  ", null, null)
                }
            }
        }

        describe("resolve는") {
            it("PENDING을 APPROVED로 전이하고 resolvedAt을 기록한다") {
                val approval = ToolApproval.create(approvalId, chatId, turnId, userId, tool, null, null)

                approval.resolve(ToolApprovalStatus.APPROVED)

                approval.status shouldBe ToolApprovalStatus.APPROVED
                approval.resolvedAt.shouldNotBeNull()
            }

            it("PENDING을 REJECTED로 전이한다") {
                val approval = ToolApproval.create(approvalId, chatId, turnId, userId, tool, null, null)

                approval.resolve(ToolApprovalStatus.REJECTED)

                approval.status shouldBe ToolApprovalStatus.REJECTED
                approval.resolvedAt.shouldNotBeNull()
            }

            it("이미 확정된 승인을 다시 resolve하면 IllegalStateException을 던진다") {
                val approval = ToolApproval.create(approvalId, chatId, turnId, userId, tool, null, null)
                approval.resolve(ToolApprovalStatus.APPROVED)

                shouldThrow<IllegalStateException> {
                    approval.resolve(ToolApprovalStatus.REJECTED)
                }
            }

            it("APPROVED/REJECTED가 아닌 decision을 넣으면 IllegalStateException을 던진다") {
                val approval = ToolApproval.create(approvalId, chatId, turnId, userId, tool, null, null)

                shouldThrow<IllegalStateException> {
                    approval.resolve(ToolApprovalStatus.PENDING)
                }
                shouldThrow<IllegalStateException> {
                    approval.resolve(ToolApprovalStatus.RESOLVING)
                }
                shouldThrow<IllegalStateException> {
                    approval.resolve(ToolApprovalStatus.PENDING)
                }
                approval.status shouldBe ToolApprovalStatus.PENDING
            }
        }
    })
