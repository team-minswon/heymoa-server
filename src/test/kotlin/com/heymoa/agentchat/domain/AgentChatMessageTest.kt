package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class AgentChatMessageTest :
    DescribeSpec({
        val chatId = "0HZX2K7M9Q4AB"

        describe("AgentChatMessage를 생성하면") {
            it("역할과 내용을 담는다") {
                val message = AgentChatMessage.create(chatId, AgentChatMessageRole.USER, "안녕")

                message.chatId shouldBe chatId
                message.role shouldBe AgentChatMessageRole.USER
                message.content shouldBe "안녕"
            }

            it("빈 내용을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    AgentChatMessage.create(chatId, AgentChatMessageRole.ASSISTANT, "  ")
                }
            }

            it("13자리가 아닌 채팅 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    AgentChatMessage.create("short", AgentChatMessageRole.USER, "안녕")
                }
            }
        }

        describe("createTool은") {
            it("TOOL 역할과 tool* 필드를 담는다") {
                val message =
                    AgentChatMessage.createTool(
                        chatId,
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
                    AgentChatMessage.createTool(chatId, "내용", "  ", null, null, null)
                }
            }
        }

        describe("create(USER/ASSISTANT)는") {
            it("tool* 필드 없이 생성된다") {
                val message = AgentChatMessage.create(chatId, AgentChatMessageRole.ASSISTANT, "안녕")

                message.toolName shouldBe null
                message.toolDecision shouldBe null
                message.toolStatus shouldBe null
                message.toolUrl shouldBe null
            }
        }
    })
