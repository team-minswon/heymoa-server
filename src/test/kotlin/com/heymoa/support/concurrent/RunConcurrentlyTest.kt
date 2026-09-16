package com.heymoa.support.concurrent

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class RunConcurrentlyTest :
    DescribeSpec({
        describe("runConcurrently는") {
            it("결과를 넘긴 순서대로 돌려주고 실패를 그 자리에 담는다") {
                val results = runConcurrently(
                    { "첫째" },
                    { error("둘째가 졌습니다") },
                    { "셋째" },
                )

                results.map { it.getOrNull() } shouldBe listOf("첫째", null, "셋째")
                results[1].exceptionOrNull()?.message shouldContain "둘째가 졌습니다"
            }

            it("모두가 시작선에 선 뒤에야 출발시킨다") {
                val started = CountDownLatch(2)
                // 둘 다 시작선에 서기 전에 출발하면 이 await가 시한을 넘긴다.
                val bothAtLine = {
                    started.countDown()
                    started.await(5, TimeUnit.SECONDS)
                }

                val results = runConcurrently(bothAtLine, bothAtLine, timeout = Duration.ofSeconds(10))

                assertThat(results.map { it.getOrThrow() }).containsExactly(true, true)
            }

            it("작업이 영영 안 끝나면 매달리지 않고 시한에서 끝낸다") {
                val neverEnds = CountDownLatch(1)

                assertThatThrownBy {
                    runConcurrently({ neverEnds.await() }, timeout = Duration.ofMillis(200))
                }.isInstanceOf(TimeoutException::class.java)

                // 풀을 shutdownNow로 닫았으므로 인터럽트가 가 스레드가 남지 않는다.
                neverEnds.countDown()
            }
        }
    })
