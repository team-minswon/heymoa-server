package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChatScope
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

class CreateAgentChatServiceTest :
    DescribeSpec({
        val handler = mockk<CreateAgentChatHandler>()
        val service = CreateAgentChatService(handler)
        val userId = "0HZX2K7M9Q4AA"
        val workspaceId = "0HZX2K7M9Q4AB"
        val command = CreateAgentChatCommand(AgentChatScope.WORKSPACE, workspaceId, null, null)
        val created = AgentChatResult(
            chatId = "0HZX2K7M9Q4AC",
            scope = AgentChatScope.WORKSPACE,
            workspaceId = workspaceId,
            noteId = null,
            title = "새 대화",
            createdAt = Instant.parse("2026-07-22T00:00:00Z"),
        )

        beforeTest {
            clearMocks(handler)
        }

        describe("에이전트 챗을 생성하면") {
            it("동시 생성 경합으로 partial unique index에 걸려도 재시도해 수렴한다") {
                var attempts = 0
                every { handler.create(userId, command) } answers {
                    attempts++
                    if (attempts < 3) throw DataIntegrityViolationException("동시 생성 경합") else created
                }

                service(userId, command) shouldBe created

                verify(exactly = 3) { handler.create(userId, command) }
            }

            it("재시도를 모두 소진하면 마지막 경합 예외를 그대로 던진다") {
                val lastFailure = DataIntegrityViolationException("3번째 경합")
                every { handler.create(userId, command) } throwsMany listOf(
                    DataIntegrityViolationException("1번째 경합"),
                    DataIntegrityViolationException("2번째 경합"),
                    lastFailure,
                )

                val thrown = shouldThrow<DataIntegrityViolationException> { service(userId, command) }

                thrown shouldBeSameInstanceAs lastFailure
                verify(exactly = 3) { handler.create(userId, command) }
            }
        }
    })
