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

        describe("deactivate는") {
            it("활성 플래그를 끈다") {
                val chat = AgentChat.createWorkspaceScope(userId, workspaceId, null)
                chat.deactivate()
                chat.active shouldBe false
            }
        }
    })
