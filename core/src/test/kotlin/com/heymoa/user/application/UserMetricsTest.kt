package com.heymoa.user.application

import com.heymoa.support.metrics.MeterCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class UserMetricsTest :
    DescribeSpec({
        describe("가입 지표는") {
            it("공급자 태그로 가입 수를 센다") {
                MeterCapture().use { capture ->
                    UserMetrics(mockk(relaxed = true)).signedUp("google")

                    capture.counter(UserMetrics.SIGNUPS, "provider", "google") shouldBe 1.0
                }
            }

            it("가입자 총수는 갱신 때만 DB 에서 읽고 실패하면 마지막 값을 유지한다") {
                val repository = mockk<UserRepository>()
                every { repository.count() } returns 7L
                MeterCapture().use { capture ->
                    val metrics = UserMetrics(repository)
                    capture.gauge(UserMetrics.REGISTERED) shouldBe 0.0

                    metrics.refresh()
                    capture.gauge(UserMetrics.REGISTERED) shouldBe 7.0

                    every { repository.count() } throws IllegalStateException("db down")
                    metrics.refresh()
                    capture.gauge(UserMetrics.REGISTERED) shouldBe 7.0
                }
            }
        }
    })
