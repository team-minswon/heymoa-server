package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe

class AgentChatTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AB"
        val workspaceId = "0HZX2K7M9Q4AA"

        describe("생성은") {
            it("워크스페이스만 든다") {
                val chat = AgentChat.create(userId, workspaceId, "질문")
                chat.workspaceId shouldBe workspaceId
            }

            /*
             * **「지금 화면에 떠 있는 대화인가」는 클라이언트가 알 일이다.** 서버가 그것을 대신
             * 기억하면 「활성 대화 하나」라는 전제가 따라붙고, 그 전제가 「대화가 여럿 산다」를
             * 막는 유일한 물건이 된다 (APP-488).
             */
            it("활성 표시를 안 든다") {
                AgentChat::class.java.declaredFields.map { it.name } shouldNotContain "active"
            }

            // 범위는 대화가 아니라 메시지가 갖는다 — 같은 대화에서 매 질문의 범위가 다를 수 있다.
            it("회의록을 소유하지 않는다") {
                AgentChat::class.java.declaredFields.map { it.name } shouldNotContain "noteId"
            }
        }

        describe("식별자 검증은") {
            it("13자리가 아닌 userId를 거부한다") {
                shouldThrow<IllegalArgumentException> { AgentChat.create("short", workspaceId, null) }
            }

            it("13자리가 아닌 workspaceId를 거부한다") {
                shouldThrow<IllegalArgumentException> { AgentChat.create(userId, "short", null) }
            }
        }

        describe("제목은") {
            it("빈 값이면 기본값으로 생성된다") {
                AgentChat.create(userId, workspaceId, "   ").title shouldBe "새 대화"
            }

            it("updateTitle로 바꾸고 빈 값은 기본값으로 되돌린다") {
                val chat = AgentChat.create(userId, workspaceId, "원래")
                chat.updateTitle("정리된 제목")
                chat.title shouldBe "정리된 제목"
                chat.updateTitle("  ")
                chat.title shouldBe "새 대화"
            }

            it("제어문자를 공백으로 접는다") {
                AgentChat.create(userId, workspaceId, "주간\n회의").title shouldBe "주간 회의"
            }

            it("200자를 넘는 제목을 거부한다") {
                val chat = AgentChat.create(userId, workspaceId, null)
                shouldThrow<IllegalArgumentException> { chat.updateTitle("가".repeat(201)) }
            }
        }
    })
