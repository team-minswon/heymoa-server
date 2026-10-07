package com.heymoa.diarization.application

import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.nio.channels.ClosedByInterruptException

class AssemblyFailureTest :
    DescribeSpec({
        describe("조립 실패를 분류할 때") {
            it("차단기가 막은 것은 차단기 이름과 함께 돌려준다") {
                val open = CallNotPermittedException.createCallNotPermittedException(
                    CircuitBreaker.ofDefaults("pyannote"),
                )

                val result = AssemblyFailure.classify(open)

                result.shouldBeInstanceOf<AssemblyFailure.CircuitOpen>().breakerName shouldBe "pyannote"
            }

            it("차단기 예외가 원인 사슬 안쪽에 있어도 차단이 아니다") {
                val open = CallNotPermittedException.createCallNotPermittedException(
                    CircuitBreaker.ofDefaults("pyannote"),
                )

                AssemblyFailure.classify(RuntimeException(open)) shouldBe AssemblyFailure.Other
            }

            it("인터럽트 계열은 원인 사슬 안쪽에 있어도 종료로 본다") {
                listOf(InterruptedException(), ClosedByInterruptException(), InterruptedIOException()).forEach {
                    AssemblyFailure.classify(RuntimeException("감쌈", IOException("또 감쌈", it))) shouldBe
                        AssemblyFailure.Interrupted
                }
            }

            it("SocketTimeoutException 은 종료가 아니다") {
                AssemblyFailure.classify(SocketTimeoutException("read timed out")) shouldBe AssemblyFailure.Other
                AssemblyFailure.classify(RuntimeException(SocketTimeoutException())) shouldBe AssemblyFailure.Other
            }

            it("원인 사슬 깊이 열 번째까지만 본다") {
                fun chain(depth: Int): Throwable {
                    var t: Throwable = InterruptedException()
                    repeat(depth - 1) { t = RuntimeException(t) }
                    return t
                }

                AssemblyFailure.classify(chain(10)) shouldBe AssemblyFailure.Interrupted
                AssemblyFailure.classify(chain(11)) shouldBe AssemblyFailure.Other
            }

            it("그 밖의 예외는 일반 실패다") {
                AssemblyFailure.classify(IllegalStateException("boom")) shouldBe AssemblyFailure.Other
            }

            it("분류만 하고 현재 스레드의 인터럽트 표시를 건드리지 않는다") {
                Thread.currentThread().interrupt()
                try {
                    AssemblyFailure.classify(InterruptedException())
                    Thread.currentThread().isInterrupted shouldBe true
                } finally {
                    Thread.interrupted()
                }
            }
        }
    })
