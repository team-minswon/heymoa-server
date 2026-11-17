package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.NamedConstraintViolation
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.springframework.dao.DataIntegrityViolationException

class StartAgentChatTurnHandlerTest :
    DescribeSpec({
        /** 실제 위반은 Hibernate `ConstraintViolationException` 을 원인 사슬에 달고 오고, 판정은 그쪽을 봅니다. */
        fun violation(constraint: String) = DataIntegrityViolationException(
            constraint,
            NamedConstraintViolation("", constraint),
        )

        val creationHandler = mockk<AgentChatTurnCreationHandler>()
        val turnRepository = mockk<AgentChatTurnRepository>()
        val handler = StartAgentChatTurnHandler(creationHandler, turnRepository)

        describe("유니크 위반을 받으면") {
            it("500이 아니라 409로 바꾸고 도는 턴의 id를 싣는다") {
                every { creationHandler.create(any(), any(), any(), any()) } throws
                    violation(DbConstraint.AGENT_CHAT_TURN_LIVE.constraintName)
                val live = mockk<AgentChatTurn>()
                every { live.id } returns "0K9GVJT2C4Q3B"
                every { turnRepository.findLiveByChatId("0K9GVJT2C4Q2A") } returns live

                val thrown = shouldThrow<AgentChatTurnInProgressException> {
                    handler.start("0HZX2K7M9Q4AC", "0K9GVJT2C4Q2A", "질문", emptyList())
                }

                thrown.activeTurnId shouldBe "0K9GVJT2C4Q3B"
            }

            it("그 사이 턴이 끝났으면 id 없이 409다") {
                every { creationHandler.create(any(), any(), any(), any()) } throws
                    violation(DbConstraint.AGENT_CHAT_TURN_LIVE.constraintName)
                every { turnRepository.findLiveByChatId(any()) } returns null

                val thrown = shouldThrow<AgentChatTurnInProgressException> {
                    handler.start("0HZX2K7M9Q4AC", "0K9GVJT2C4Q2A", "질문", emptyList())
                }

                thrown.activeTurnId shouldBe null
            }

            it("살아 있는 턴 제약이 아니면 그대로 올린다") {
                every { creationHandler.create(any(), any(), any(), any()) } throws
                    violation("fk_agent_chat_turns_chat")

                shouldThrow<DataIntegrityViolationException> {
                    handler.start("0HZX2K7M9Q4AC", "0K9GVJT2C4Q2A", "질문", emptyList())
                }
            }
        }
    })
