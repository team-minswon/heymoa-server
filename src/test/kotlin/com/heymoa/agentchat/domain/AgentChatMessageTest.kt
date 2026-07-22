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
    })
