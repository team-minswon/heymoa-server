package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.common.infra.persistence.DbConstraint
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import java.sql.SQLException

/**
 * **사전 확인을 지나온 경합**만 여기 온다. 두 요청이 둘 다 「도는 턴 없음」을 보고 통과한 뒤
 * `uq_agent_chat_turns_live` 가 뒤늦게 하나를 막는 순간이다.
 *
 * 통합 검사(`AgentChatTurnConcurrencyIT`)는 스레드 둘로 같은 상황을 만들지만, 사전 확인이
 * 잡았는지 DB 제약이 잡았는지 **가릴 수 없다.** 이 분기가 실제로 409를 내는지는 여기서만
 * 확정적으로 보인다 — 안 보면 그 자리가 조용히 500이 된다.
 */
class StartAgentChatTurnHandlerTest :
    DescribeSpec({
        /**
         * **메시지에 이름만 적은 목은 진짜를 안 흉내 낸다.** 실제 위반은 Hibernate 의
         * `ConstraintViolationException` 을 원인 사슬에 달고 오고, 판정이 보는 것은 그쪽이다.
         */
        fun violation(constraint: String) = DataIntegrityViolationException(
            constraint,
            ConstraintViolationException("", SQLException(), constraint),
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

            // 경합에서 그 사이 턴이 끝났다. 화면은 이것도 「다시 물어봐라」로 읽는다.
            it("그 사이 턴이 끝났으면 id 없이 409다") {
                every { creationHandler.create(any(), any(), any(), any()) } throws
                    violation(DbConstraint.AGENT_CHAT_TURN_LIVE.constraintName)
                every { turnRepository.findLiveByChatId(any()) } returns null

                val thrown = shouldThrow<AgentChatTurnInProgressException> {
                    handler.start("0HZX2K7M9Q4AC", "0K9GVJT2C4Q2A", "질문", emptyList())
                }

                thrown.activeTurnId shouldBe null
            }

            // 외래키·NOT NULL 위반까지 「이미 진행 중」으로 답하면 사용자에게 엉뚱한 안내를 하고
            // 버그가 조용히 묻힌다. 살아 있는 턴 제약이 아니면 그대로 올려 500 과 알람으로 드러낸다.
            it("살아 있는 턴 제약이 아니면 그대로 올린다") {
                every { creationHandler.create(any(), any(), any(), any()) } throws
                    violation("fk_agent_chat_turns_chat")

                shouldThrow<DataIntegrityViolationException> {
                    handler.start("0HZX2K7M9Q4AC", "0K9GVJT2C4Q2A", "질문", emptyList())
                }
            }
        }
    })
