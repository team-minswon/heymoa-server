package com.heymoa.auth.infra

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.application.exception.DesktopLoginRateLimitedException
import com.heymoa.auth.infra.persistence.DesktopAuthFlowJpaRepository
import com.heymoa.auth.presentation.api.DesktopAuthController
import com.heymoa.auth.presentation.api.dto.DesktopLoginStartRequest
import com.heymoa.shared.infra.DesktopAuthProperties
import com.heymoa.support.AbstractIntegrationTest
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.mock.web.MockHttpServletRequest
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DesktopLoginAdmissionIT(
    private val redis: StringRedisTemplate,
    private val handler: DesktopAuthHandler,
    private val flows: DesktopAuthFlowJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `유입 초과는 실제 DB에 새 로그인 행을 만들지 않는다`() {
        val admission = DesktopLoginAdmission(redis, DesktopAuthProperties(admissionPerIp = 1), SimpleMeterRegistry())
        val controller = DesktopAuthController(handler, admission, mockk(), "https://api.test")
        val request = MockHttpServletRequest().apply { remoteAddr = "192.0.2.10" }
        val body = DesktopLoginStartRequest("s".repeat(43), "c".repeat(43))
        controller.start(body, request)
        assertThat(flows.count()).isEqualTo(1)
        assertThatThrownBy {
            controller.start(body, request)
        }.isInstanceOf(DesktopLoginRateLimitedException::class.java)
        assertThat(flows.count()).isEqualTo(1)
    }

    @Test
    fun `여러 제한기의 동시 요청은 전역 한도를 공유한다`() {
        val properties = DesktopAuthProperties(admissionGlobal = 7, admissionPerIp = 50)
        val meters = SimpleMeterRegistry()
        val limiters = List(2) { DesktopLoginAdmission(redis, properties, meters) }
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(8)
        try {
            val calls = List(30) { index ->
                executor.submit(
                    Callable {
                        check(start.await(10, TimeUnit.SECONDS))
                        runCatching { limiters[index % 2].admit("192.0.2.$index") }
                    },
                )
            }
            start.countDown()
            val results = calls.map { it.get(10, TimeUnit.SECONDS) }
            assertThat(results.count { it.isSuccess }).isEqualTo(7)
            assertThat(results.filter { it.isFailure }.map { it.exceptionOrNull() })
                .allMatch { it is DesktopLoginRateLimitedException }
            assertThat(meters.get("heymoa.desktop.login.admission").tag("result", "accepted").counter().count())
                .isEqualTo(7.0)
        } finally {
            start.countDown()
            executor.shutdownNow()
            meters.close()
        }
    }

    @Test
    fun `IP 거부는 전역 여유를 소비하지 않고 창이 만료되면 다시 허용한다`() {
        val properties = DesktopAuthProperties(admissionGlobal = 2, admissionPerIp = 1)
        val limiter = DesktopLoginAdmission(redis, properties, SimpleMeterRegistry())
        limiter.admit("192.0.2.1")
        repeat(4) {
            assertThatThrownBy { limiter.admit("192.0.2.1") }
                .isInstanceOfSatisfying(DesktopLoginRateLimitedException::class.java) { e ->
                    assertThat(e.retryAfterSeconds).isPositive()
                }
        }
        limiter.admit("192.0.2.2")
        assertThatThrownBy { limiter.admit("192.0.2.3") }.isInstanceOf(DesktopLoginRateLimitedException::class.java)
        // 실시간 대기 대신 실제 저장소의 TTL을 만료시킵니다.
        redis.keys("heymoa:{desktop-login}:*").forEach { redis.expire(it, Duration.ZERO) }
        limiter.admit("192.0.2.1")
    }
}
