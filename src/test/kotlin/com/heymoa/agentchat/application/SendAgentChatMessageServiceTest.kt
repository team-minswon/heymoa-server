package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.user.application.UserNameHandler
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify

/**
 * ai 호출이 실패했을 때 **턴이 어떤 실패 코드로 굳는지** 본다.
 *
 * 그 코드가 곧 화면의 「다시 시도」다 — `retryable` 이 `false` 면 버튼이 안 그려진다. 그래서
 * **차단기가 열렸을 때 무엇으로 굳는가**가 사용자에게 바로 보인다.
 *
 * 회로가 열리면 애스펙트가 메서드 앞에서 끊으므로 클라이언트가 만드는
 * [AgentChatStreamException] 이 아니라 `CallNotPermittedException` 이 올라온다. 그것을 안 가르면
 * 실제 upstream 장애가 `INTERNAL_ERROR`(재시도 불가)로 굳어, **30초 뒤면 될 일**을 화면이
 * 영구 실패로 그린다.
 */
class SendAgentChatMessageServiceTest :
    DescribeSpec({
        describe("ai 디스패치가 실패하면") {
            it("열린 회로는 재시도 가능한 upstream 장애로 굳는다") {
                settledCodeWhenDispatchThrows(openCircuitFailure()) shouldBe TurnFailureCode.UPSTREAM_ERROR
                TurnFailureCode.UPSTREAM_ERROR.retryable shouldBe true
            }

            it("클라이언트가 4xx 로 번역한 거절은 재시도 불가로 굳는다") {
                val rejected = AgentChatStreamException(failureCode = TurnFailureCode.UPSTREAM_REJECTED)

                settledCodeWhenDispatchThrows(rejected) shouldBe TurnFailureCode.UPSTREAM_REJECTED
                TurnFailureCode.UPSTREAM_REJECTED.retryable shouldBe false
            }

            it("정체를 모르는 실패는 내부 오류로 굳는다") {
                settledCodeWhenDispatchThrows(IllegalStateException("어딘가 깨졌다")) shouldBe
                    TurnFailureCode.INTERNAL_ERROR
            }
        }
    })

/**
 * **진짜 차단기에서 받는다.** 손으로 `CallNotPermittedException` 을 만들면 그 생성자 시그니처를
 * 되읽을 뿐이라, r4j 가 던지는 것이 달라지는 날 이 검사가 안 잡는다.
 */
private fun openCircuitFailure(): Throwable {
    val breaker = CircuitBreaker.ofDefaults("test").apply { transitionToOpenState() }
    return runCatching { breaker.executeCallable { } }.exceptionOrNull()!!
}

private const val CHAT_ID = "0RN0G92Y51MY0"
private const val USER_ID = "0RN0G92Y51MY1"
private const val TURN_ID = "0RN0G92Y51MY2"
private const val WORKSPACE_ID = "0RN0G92Y51MY3"

/** 실제 [SendAgentChatMessageService] 를 돌려 정산에 넘어간 코드를 꺼낸다. */
private fun settledCodeWhenDispatchThrows(failure: Throwable): TurnFailureCode {
    val settle = mockk<SettleAgentChatTurnHandler>(relaxed = true)
    val dispatch = mockk<DispatchAgentChatHandler>()
    val chat = mockk<AgentChat>(relaxed = true)
    every { chat.workspaceId } returns WORKSPACE_ID
    every {
        dispatch.start(any(), any(), any(), any(), any(), any(), any(), any())
    } throws failure

    val service = SendAgentChatMessageService(
        agentChatAccessHandler = mockk {
            every { requireOwnedChatWithCurrentMembership(USER_ID, CHAT_ID) } returns chat
        },
        scopeAccessHandler = mockk(relaxed = true),
        startAgentChatTurnHandler = mockk {
            every { start(any(), any(), any(), any()) } returns mockk { every { turnId } returns TURN_ID }
        },
        toolCredentialsHandler = mockk(relaxed = true),
        userNameHandler = mockk<UserNameHandler> { every { requireName(USER_ID) } returns "테스터" },
        dispatchAgentChatHandler = dispatch,
        settleAgentChatTurnHandler = settle,
    )

    service(USER_ID, CHAT_ID, "안녕", emptyList(), emptyList())

    val forced = slot<Forced>()
    verify { settle.settle(CHAT_ID, TURN_ID, capture(forced)) }
    return (forced.captured as Forced.Failed).code
}
