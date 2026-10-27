package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ClaimedApproval
import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentchat.infra.ai.AgentChatAiClient
import com.heymoa.shared.domain.Language
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Instant

/**
 * ai 가 「자리 없음」이면 한 번 더 보낸다. 앞단(Service Connect)이 요청마다 태스크를 고르니
 * 다음 요청은 다른 태스크로 갈 수 있다 — 한 태스크가 찼다고 전체가 찬 것은 아니다.
 */
class DispatchAgentChatHandlerTest :
    DescribeSpec({
        val client = mockk<AgentChatAiClient>()
        val repository = mockk<AgentChatTurnRepository>(relaxed = true)
        val chats = mockk<AgentChatRepository> { every { findById(any()) } returns null }
        val handler = DispatchAgentChatHandler(
            client,
            mockk(relaxed = true),
            mockk<WorkspaceMemberNameHandler> { every { requireName(any(), any()) } returns "민수" },
            repository,
            Clock.systemUTC(),
            mockk(relaxed = true),
            chats,
        )

        // 스펙 인스턴스 하나를 두 검사가 나눈다. 안 비우면 앞 검사의 호출 수가 뒤 검사의 「두 번」을 채운다.
        beforeTest {
            clearMocks(client, repository, chats)
            every { chats.findById(any()) } returns null
            every { repository.findById(any()) } returns mockk {
                every { updatedAt } returns Instant.parse("2026-10-06T00:00:00Z")
            }
        }

        fun start() =
            handler.start("0RN0G92Y51MY0", "0RN0G92Y51MY3", "0RN0G92Y51MY2", "0RN0G92Y51MY1", "안녕", emptyList())

        it("시작과 승인 재개는 저장한 대화 언어를 보냅니다") {
            val userId = "0RN0G92Y51MY1"
            every { chats.findById(any()) } returns mockk<AgentChat> {
                every { language } returns Language.EN
            }
            every { client.start(any(), any()) } returns null
            every { client.resume(any(), any(), any()) } returns null
            start()
            verify { client.start(any(), match { it.language == "en" }) }

            val claimed = ClaimedApproval("0RN0G92Y51MY2", "0RN0G92Y51MY3", "안녕", emptyList())
            handler.resume("0RN0G92Y51MY0", "0RN0G92Y51MY4", ToolApprovalDecision.APPROVED, userId, claimed)
            verify { client.resume(any(), any(), match { it.language == "en" }) }
        }

        it("첫 태스크가 차면 한 번 더 보내 받는다") {
            every { client.start(any(), any()) } throws AgentChatAiBusyException(10) andThen null

            start()

            verify(exactly = 2) { client.start(any(), any()) }
        }

        it("두 번 다 차면 바쁘다고 올린다 — 세 번째는 안 보낸다") {
            every { client.start(any(), any()) } throws AgentChatAiBusyException(10)

            shouldThrow<AgentChatAiBusyException> { start() }

            verify(exactly = 2) { client.start(any(), any()) }
        }
        it("지원 token 은 DB에 남기고 구 AI의 null 접수는 기존 행을 건드리지 않는다") {
            val token = "17c8a692-5d24-4a1d-a893-934889623e68"
            every { client.start(any(), any()) } returns token
            start()
            verify(exactly = 1) { repository.recordHeartbeatToken("0RN0G92Y51MY2", token, any(), any()) }
            clearMocks(repository)
            every { client.start(any(), any()) } returns null
            start()
            verify(exactly = 0) { repository.recordHeartbeatToken(any(), any(), any(), any()) }
        }

        it("AI가 이미 접수한 뒤 지원 기록에 실패하면 legacy 창으로 두고 허위 실패를 만들지 않는다") {
            every { client.start(any(), any()) } returns "17c8a692-5d24-4a1d-a893-934889623e68"
            every { repository.recordHeartbeatToken(any(), any(), any(), any()) } throws
                IllegalStateException("db down")
            start()
            verify(exactly = 1) { client.start(any(), any()) }
        }
    })
