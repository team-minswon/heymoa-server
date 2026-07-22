package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class AgentChatTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AF"

        describe("AgentChat을 생성하면") {
            it("제목과 노트 연결을 담는다") {
                val chat = AgentChat.create(userId, noteId, "회의 후속")

                chat.userId shouldBe userId
                chat.noteId shouldBe noteId
                chat.title shouldBe "회의 후속"
            }

            it("제목이 비면 기본 제목을 쓴다") {
                AgentChat.create(userId, null, null).title shouldBe "새 대화"
                AgentChat.create(userId, null, "   ").title shouldBe "새 대화"
            }

            it("열세 자리가 아닌 유저 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> { AgentChat.create("short", null, null) }
            }
        }

        describe("AgentChatMessage를 생성하면") {
            it("역할과 내용을 담는다") {
                val message = AgentChatMessage.create(userId, AgentChatMessageRole.USER, "안녕")

                message.role shouldBe AgentChatMessageRole.USER
                message.content shouldBe "안녕"
            }

            it("빈 내용을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    AgentChatMessage.create(userId, AgentChatMessageRole.ASSISTANT, "  ")
                }
            }
        }
    })
