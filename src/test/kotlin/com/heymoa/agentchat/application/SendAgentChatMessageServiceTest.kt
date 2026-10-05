package com.heymoa.agentchat.application

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.application.exception.AgentChatBusyException
import com.heymoa.agentchat.application.exception.AgentChatDispatchException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.AgentChatMetrics
import com.heymoa.agentchat.infra.redis.AgentChatStreamWriter
import com.heymoa.common.infra.TestTraffic
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.slf4j.LoggerFactory
import org.springframework.web.client.ResourceAccessException
import java.net.SocketTimeoutException

/**
 * ai 호출이 실패했을 때 **턴이 어떤 실패 코드로 굳는지** 본다.
 *
 * 그 코드가 곧 화면의 「다시 시도」다 — `retryable` 이 `false` 면 버튼이 안 그려진다. 그래서
 * **차단기가 열렸을 때 무엇으로 굳는가**가 사용자에게 바로 보인다.
 *
 * 회로가 열리면 애스펙트가 메서드 앞에서 끊으므로 클라이언트가 만드는
 * [AgentChatDispatchException] 이 아니라 `CallNotPermittedException` 이 올라온다. 그것을 안 가르면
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
                val rejected = AgentChatDispatchException(failureCode = TurnFailureCode.UPSTREAM_REJECTED)

                settledCodeWhenDispatchThrows(rejected) shouldBe TurnFailureCode.UPSTREAM_REJECTED
                TurnFailureCode.UPSTREAM_REJECTED.retryable shouldBe false
            }

            it("정체를 모르는 실패는 내부 오류로 굳는다") {
                settledCodeWhenDispatchThrows(IllegalStateException("어딘가 깨졌다")) shouldBe
                    TurnFailureCode.INTERNAL_ERROR
            }
        }

        describe("ai 가 자리가 없다고 하면 (몰림)") {
            it("턴을 지우고 다시 시도 시각과 함께 거절한다 — 202 를 주지 않는다") {
                val f = Fixture(AgentChatAiBusyException(retryAfterSeconds = 10))

                val busy = shouldThrow<AgentChatBusyException> { f.send() }

                busy.retryAfterSeconds shouldBe 10
                verify { f.start.discard(TURN_ID) }
                verify(exactly = 0) { f.settle.settle(any(), any(), Settler.SEND, any()) }
            }

            it("턴을 못 지우면 재시도 가능한 실패로 굳히고 턴 id 를 준다 — 안 그러면 대화가 워치독까지 막힌다") {
                val f = Fixture(AgentChatAiBusyException(retryAfterSeconds = 10))
                every { f.start.discard(TURN_ID) } throws IllegalStateException("DB 연결이 끊겼다")

                f.send() shouldBe TURN_ID

                verify {
                    f.settle.settle(CHAT_ID, TURN_ID, Settler.SEND, Forced.Failed(TurnFailureCode.UPSTREAM_ERROR))
                }
            }

            it("턴을 못 지운 WARN 은 스택 없이 예외 이름만 남긴다 — 예외 메시지가 로그로 새면 안 된다") {
                val f = Fixture(AgentChatAiBusyException(retryAfterSeconds = 10))
                every { f.start.discard(TURN_ID) } throws IllegalStateException("secret-db-detail")
                val logger = LoggerFactory.getLogger(SendAgentChatMessageService::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)
                try {
                    f.send()
                } finally {
                    logger.detachAppender(appender)
                }

                val event = appender.list.single()
                event.throwableProxy shouldBe null
                event.formattedMessage shouldBe
                    "턴 삭제 실패: chatId=$CHAT_ID, turnId=$TURN_ID, exception=IllegalStateException"
            }
        }

        describe("ai 호출이 시간을 넘기면") {
            it("실패로 굳히고 ai 에 중지를 알린다 — 아니면 ai 가 아무도 안 보는 턴을 끝까지 돌린다") {
                val timeout = AgentChatDispatchException(
                    "heymoa-ai 에 닿지 못했습니다.",
                    ResourceAccessException("read timed out", SocketTimeoutException("Read timed out")),
                    TurnFailureCode.UPSTREAM_ERROR,
                )
                val f = Fixture(timeout)

                f.send() shouldBe TURN_ID

                verify {
                    f.settle.settle(CHAT_ID, TURN_ID, Settler.SEND, Forced.Failed(TurnFailureCode.UPSTREAM_ERROR))
                }
                verify { f.writer.markCancelled(TURN_ID) }
            }

            it("닿지도 못한 실패(연결 거부)에는 중지를 안 세운다 — ai 에 턴이 없다") {
                val refused = AgentChatDispatchException(
                    "heymoa-ai 에 닿지 못했습니다.",
                    ResourceAccessException("Connection refused", java.net.ConnectException("Connection refused")),
                    TurnFailureCode.UPSTREAM_ERROR,
                )
                val f = Fixture(refused)

                f.send()

                verify(exactly = 0) { f.writer.markCancelled(any()) }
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

/** 실제 [SendAgentChatMessageService] 를 돌린다. 디스패치만 [failure] 로 실패한다. */
private class Fixture(failure: Throwable) {
    val settle = mockk<SettleAgentChatTurnHandler>(relaxed = true)
    val writer = mockk<AgentChatStreamWriter>(relaxed = true)
    val start = mockk<StartAgentChatTurnHandler>(relaxed = true) {
        every { start(any(), any(), any(), any()) } returns TURN_ID
    }
    private val dispatch = mockk<DispatchAgentChatHandler> {
        every { start(any(), any(), any(), any(), any(), any()) } throws failure
    }
    private val chat = mockk<AgentChat>(relaxed = true) { every { workspaceId } returns WORKSPACE_ID }
    private val service = SendAgentChatMessageService(
        agentChatAccessHandler = mockk {
            every { requireOwnedChatWithCurrentMembership(USER_ID, CHAT_ID) } returns chat
        },
        scopeAccessHandler = mockk(relaxed = true),
        startAgentChatTurnHandler = start,
        dispatchAgentChatHandler = dispatch,
        settleAgentChatTurnHandler = settle,
        streamWriter = writer,
        metrics = AgentChatMetrics(TestTraffic(emptySet())),
    )

    fun send(): String = service(USER_ID, CHAT_ID, "안녕", emptyList(), emptyList())
}

/** 정산에 넘어간 코드를 꺼낸다. */
private fun settledCodeWhenDispatchThrows(failure: Throwable): TurnFailureCode {
    val f = Fixture(failure)
    f.send()
    val forced = slot<Forced>()
    verify { f.settle.settle(CHAT_ID, TURN_ID, Settler.SEND, capture(forced)) }
    return (forced.captured as Forced.Failed).code
}
