package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class NoteSharedChatMessageTest :
    DescribeSpec({
        val chatId = "0HZX2K7M9Q4AB"
        val userId = "0HZX2K7M9Q4AC"

        describe("create는") {
            it("USER 메시지는 authorUserId와 함께 생성된다") {
                val message = NoteSharedChatMessage.create(chatId, NoteSharedChatMessageRole.USER, userId, "질문")

                message.role shouldBe NoteSharedChatMessageRole.USER
                message.authorUserId shouldBe userId
                message.toolName shouldBe null
            }

            it("USER 메시지에 authorUserId가 없으면 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    NoteSharedChatMessage.create(chatId, NoteSharedChatMessageRole.USER, null, "질문")
                }
            }

            it("ASSISTANT 메시지는 authorUserId 없이 생성된다") {
                val message = NoteSharedChatMessage.create(chatId, NoteSharedChatMessageRole.ASSISTANT, null, "답변")

                message.role shouldBe NoteSharedChatMessageRole.ASSISTANT
                message.authorUserId shouldBe null
            }

            it("ASSISTANT 메시지에 authorUserId가 있으면 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    NoteSharedChatMessage.create(chatId, NoteSharedChatMessageRole.ASSISTANT, userId, "답변")
                }
            }

            it("빈 내용을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    NoteSharedChatMessage.create(chatId, NoteSharedChatMessageRole.USER, userId, "   ")
                }
            }

            it("13자리가 아닌 채팅 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    NoteSharedChatMessage.create("short", NoteSharedChatMessageRole.ASSISTANT, null, "답변")
                }
            }
        }

        describe("createTool은") {
            it("TOOL 역할과 tool* 필드를 담는다") {
                val message = NoteSharedChatMessage.createTool(
                    chatId,
                    "이슈를 생성했습니다",
                    "create_issue",
                    "APPROVED",
                    "SUCCESS",
                    "https://linear.app/issue/1",
                )

                message.role shouldBe NoteSharedChatMessageRole.TOOL
                message.authorUserId shouldBe null
                message.toolName shouldBe "create_issue"
                message.toolDecision shouldBe "APPROVED"
                message.toolStatus shouldBe "SUCCESS"
                message.toolUrl shouldBe "https://linear.app/issue/1"
            }

            it("toolName이 비어 있으면 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    NoteSharedChatMessage.createTool(chatId, "내용", "  ", null, null, null)
                }
            }
        }
    })
