package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class AgentChatTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AB"
        val workspaceId = "0HZX2K7M9Q4AA"
        val noteId = "0HZX2K7M9Q4AF"

        describe("워크스페이스 스코프 생성은") {
            it("noteId 없이 활성 상태로 생성된다") {
                val chat = AgentChat.createWorkspaceScope(userId, workspaceId, "질문")
                chat.scope shouldBe AgentChatScope.WORKSPACE
                chat.workspaceId shouldBe workspaceId
                chat.noteId shouldBe null
                chat.active shouldBe true
            }
        }

        describe("노트 스코프 생성은") {
            it("workspaceId와 noteId를 함께 저장한다") {
                val chat = AgentChat.createNoteScope(userId, workspaceId, noteId, null)
                chat.scope shouldBe AgentChatScope.NOTE
                chat.workspaceId shouldBe workspaceId
                chat.noteId shouldBe noteId
            }

            it("13자리가 아닌 noteId를 거부한다") {
                shouldThrow<IllegalArgumentException> { AgentChat.createNoteScope(userId, workspaceId, "short", null) }
            }
        }

        describe("식별자 검증은") {
            it("13자리가 아닌 userId를 거부한다") {
                shouldThrow<IllegalArgumentException> { AgentChat.createWorkspaceScope("short", workspaceId, null) }
            }

            it("13자리가 아닌 workspaceId를 거부한다") {
                shouldThrow<IllegalArgumentException> { AgentChat.createWorkspaceScope(userId, "short", null) }
            }
        }

        describe("제목은") {
            it("빈 값이면 기본값으로 생성된다") {
                AgentChat.createWorkspaceScope(userId, workspaceId, "   ").title shouldBe "새 대화"
            }

            it("updateTitle로 바꾸고 빈 값은 기본값으로 되돌린다") {
                val chat = AgentChat.createWorkspaceScope(userId, workspaceId, "원래")
                chat.updateTitle("정리된 제목")
                chat.title shouldBe "정리된 제목"
                chat.updateTitle("  ")
                chat.title shouldBe "새 대화"
            }

            it("제어문자를 공백으로 접는다") {
                AgentChat.createWorkspaceScope(userId, workspaceId, "주간\n회의").title shouldBe "주간 회의"
            }

            it("200자를 넘는 제목을 거부한다") {
                val chat = AgentChat.createWorkspaceScope(userId, workspaceId, null)
                shouldThrow<IllegalArgumentException> { chat.updateTitle("가".repeat(201)) }
            }
        }

        describe("deactivate는") {
            it("활성 플래그를 끈다") {
                val chat = AgentChat.createWorkspaceScope(userId, workspaceId, null)
                chat.deactivate()
                chat.active shouldBe false
            }
        }
    })
