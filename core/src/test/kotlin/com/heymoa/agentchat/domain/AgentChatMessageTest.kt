package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class AgentChatMessageTest :
    DescribeSpec({
        val chatId = "0HZX2K7M9Q4AB"

        describe("AgentChatMessage를 생성하면") {
            it("역할과 내용을 담는다") {
                val message = AgentChatMessage.createUser(chatId, null, "안녕", emptyList())

                message.chatId shouldBe chatId
                message.role shouldBe AgentChatMessageRole.USER
                message.content shouldBe "안녕"
            }

            it("빈 내용을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    AgentChatMessage.createAssistant(chatId, null, "  ", emptyList())
                }
            }
        }

        describe("createTool은") {
            it("TOOL 역할과 tool* 필드를 담는다") {
                val message =
                    AgentChatMessage.createTool(
                        chatId,
                        null,
                        "승인되었습니다",
                        "send_email",
                        "APPROVED",
                        "SUCCESS",
                        "https://example.com/result",
                    )

                message.role shouldBe AgentChatMessageRole.TOOL
                message.toolName shouldBe "send_email"
                message.toolDecision shouldBe "APPROVED"
                message.toolStatus shouldBe "SUCCESS"
                message.toolUrl shouldBe "https://example.com/result"
            }

            it("toolName이 비어 있으면 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    AgentChatMessage.createTool(chatId, null, "내용", "  ", null, null, null)
                }
            }
        }

        describe("createUser·createAssistant는") {
            it("tool* 필드 없이 생성된다") {
                val message = AgentChatMessage.createAssistant(chatId, null, "안녕", emptyList())

                message.toolName shouldBe null
                message.toolDecision shouldBe null
                message.toolStatus shouldBe null
                message.toolUrl shouldBe null
            }

            it("USER는 scope를, ASSISTANT는 refs를 든다") {
                val note = ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AF")

                val user = AgentChatMessage.createUser(chatId, null, "질문", listOf(note))
                user.scope shouldBe listOf(note)
                user.refs shouldBe null

                val assistant = AgentChatMessage.createAssistant(chatId, null, "답", listOf(note))
                assistant.scope shouldBe null
                assistant.refs shouldBe listOf(note)
            }

            it("USER의 scope는 제목을 안 든다") {
                val titled = ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AF", "9월 킥오프")

                val user = AgentChatMessage.createUser(chatId, null, "질문", listOf(titled))

                user.scope shouldBe listOf(ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AF", null))
            }

            it("ASSISTANT의 refs는 제목을 그대로 든다") {
                val titled = ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AF", "9월 킥오프")

                AgentChatMessage.createAssistant(chatId, null, "답", listOf(titled)).refs shouldBe listOf(titled)
            }

            it("빈 범위는 null로 접는다") {
                AgentChatMessage.createUser(chatId, null, "질문", emptyList()).scope shouldBe null
                AgentChatMessage.createAssistant(chatId, null, "답", emptyList()).refs shouldBe null
            }
        }
    })
