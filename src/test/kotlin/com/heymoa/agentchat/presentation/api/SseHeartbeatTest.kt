package com.heymoa.agentchat.presentation.api

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.CapturingSlot
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicBoolean

class SseHeartbeatTest :
    DescribeSpec({
        // 실시간 10초를 기다리지 않도록 스케줄러를 가로채 타이머가 깨는 순간만 직접 재현한다.
        fun schedulerWith(tick: CapturingSlot<Runnable>, future: ScheduledFuture<*>) =
            mockk<ScheduledExecutorService>().also {
                every { it.scheduleAtFixedRate(capture(tick), any(), any(), any()) } returns future
            }

        describe("withHeartbeat는") {
            it("중계가 도는 동안 keepalive comment를 반복 발행하고 중계가 끝나면 타이머를 취소한다") {
                val emitter = mockk<SseEmitter>()
                val sent = mutableListOf<SseEmitter.SseEventBuilder>()
                every { emitter.send(capture(sent)) } just Runs
                val tick = slot<Runnable>()
                val future = mockk<ScheduledFuture<*>>(relaxed = true)

                withHeartbeat(schedulerWith(tick, future), emitter, AtomicBoolean(false)) {
                    // upstream이 조용해도(중계가 아무 이벤트도 내지 않아도) 타이머는 계속 돈다.
                    tick.captured.run()
                    tick.captured.run()
                }

                sent shouldHaveSize 2
                sent.forEach { builder ->
                    builder.build().joinToString("") { it.data.toString() } shouldContain ":keepalive"
                }
                // 중계가 끝났는데 타이머가 남으면 완료된 emitter에 계속 쓴다.
                verify(exactly = 1) { future.cancel(false) }
            }

            it("중계가 예외로 끝나도 타이머를 취소한다") {
                val tick = slot<Runnable>()
                val future = mockk<ScheduledFuture<*>>(relaxed = true)

                shouldThrow<IllegalStateException> {
                    withHeartbeat(schedulerWith(tick, future), mockk(), AtomicBoolean(false)) {
                        throw IllegalStateException("중계 실패")
                    }
                }

                verify(exactly = 1) { future.cancel(false) }
            }

            it("heartbeat 전송이 실패하면 취소 신호를 세운다") {
                // 전송 실패 = 클라이언트가 끊겼다. 중계는 이 신호를 보고 다음 입력 행에서 스스로 끝난다.
                val emitter = mockk<SseEmitter>()
                every { emitter.send(any<SseEmitter.SseEventBuilder>()) } throws IOException("broken pipe")
                val tick = slot<Runnable>()
                val cancelled = AtomicBoolean(false)

                withHeartbeat(schedulerWith(tick, mockk(relaxed = true)), emitter, cancelled) {
                    // 실제 스케줄러라면 여기서 던진 예외가 이후 주기 실행을 멈춘다.
                    shouldThrow<IOException> { tick.captured.run() }
                }

                cancelled.get() shouldBe true
            }
        }
    })
