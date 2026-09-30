package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.infra.ai.AgentChatAiClient
import com.heymoa.user.application.UserNameHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.andThenJust
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

/**
 * ai 가 「자리 없음」이면 한 번 더 보낸다. 앞단(Service Connect)이 요청마다 태스크를 고르니
 * 다음 요청은 다른 태스크로 갈 수 있다 — 한 태스크가 찼다고 전체가 찬 것은 아니다.
 */
class DispatchAgentChatHandlerTest :
    DescribeSpec({
        val client = mockk<AgentChatAiClient>()
        val handler = DispatchAgentChatHandler(
            client,
            mockk(relaxed = true),
            mockk<UserNameHandler> { every { requireName(any()) } returns "민수" },
        )

        // 스펙 인스턴스 하나를 두 검사가 나눈다. 안 비우면 앞 검사의 호출 수가 뒤 검사의 「두 번」을 채운다.
        beforeTest { clearMocks(client) }

        fun start() =
            handler.start("0RN0G92Y51MY0", "0RN0G92Y51MY3", "0RN0G92Y51MY2", "0RN0G92Y51MY1", "안녕", emptyList())

        it("첫 태스크가 차면 한 번 더 보내 받는다") {
            every { client.start(any(), any()) } throws AgentChatAiBusyException(10) andThenJust Runs

            start()

            verify(exactly = 2) { client.start(any(), any()) }
        }

        it("두 번 다 차면 바쁘다고 올린다 — 세 번째는 안 보낸다") {
            every { client.start(any(), any()) } throws AgentChatAiBusyException(10)

            shouldThrow<AgentChatAiBusyException> { start() }

            verify(exactly = 2) { client.start(any(), any()) }
        }
    })
