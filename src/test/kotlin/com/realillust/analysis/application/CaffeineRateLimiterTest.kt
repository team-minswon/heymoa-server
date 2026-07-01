package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.exception.RateLimitExceededException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class CaffeineRateLimiterTest :
    DescribeSpec({
        class MutableClock(private var instant: Instant) : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId?): Clock = this
            override fun instant(): Instant = instant
            fun advance(duration: Duration) {
                instant = instant.plus(duration)
            }
        }

        val objectMapper = ObjectMapper()

        describe("CaffeineRateLimiter") {
            val properties = AnalysisRateLimitProperties(
                perSecondLimit = 2,
                tenMinuteLimit = 5,
                cacheTtl = Duration.ofMinutes(15),
                maximumSize = 1000,
            )
            val initialInstant = Instant.parse("2026-07-01T10:00:00Z")
            val mutableClock = MutableClock(initialInstant)
            val rateLimiter = CaffeineRateLimiter(properties, mutableClock)

            val context = AnalysisAdmissionContext(
                organizationId = 1L,
                apiKeyId = 999L,
                requestPayload = objectMapper.readTree("{}"),
            )

            it("다른 API Key를 사용하더라도 같은 조직 ID를 공유하면 Rate Limit에 공동으로 적용받는다") {
                val freshClock = MutableClock(initialInstant)
                val freshRateLimiter = CaffeineRateLimiter(properties, freshClock)

                val key1Context = AnalysisAdmissionContext(
                    organizationId = 1L,
                    apiKeyId = 999L,
                    requestPayload = objectMapper.readTree("{}"),
                )
                val key2Context = AnalysisAdmissionContext(
                    organizationId = 1L,
                    apiKeyId = 888L,
                    requestPayload = objectMapper.readTree("{}"),
                )

                freshRateLimiter.check(key1Context)
                freshRateLimiter.check(key2Context)

                shouldThrow<RateLimitExceededException> {
                    freshRateLimiter.check(key1Context)
                }
            }

            it("제한 범위 내의 요청은 예외 없이 허용된다") {
                val freshClock = MutableClock(initialInstant)
                val freshRateLimiter = CaffeineRateLimiter(properties, freshClock)

                freshRateLimiter.check(context) // 1회
                freshRateLimiter.check(context) // 2회 (1초에 2회 허용)
            }

            it("1초에 허용 한도를 초과하면 RateLimitExceededException 예외를 발생시킨다") {
                val freshClock = MutableClock(initialInstant)
                val freshRateLimiter = CaffeineRateLimiter(properties, freshClock)

                freshRateLimiter.check(context)
                freshRateLimiter.check(context)
                shouldThrow<RateLimitExceededException> {
                    freshRateLimiter.check(context)
                }
            }

            it("1초가 경과하면 1초 버킷이 초기화되어 다시 요청을 보낼 수 있다") {
                val freshClock = MutableClock(initialInstant)
                val freshRateLimiter = CaffeineRateLimiter(properties, freshClock)

                freshRateLimiter.check(context)
                freshRateLimiter.check(context)
                shouldThrow<RateLimitExceededException> {
                    freshRateLimiter.check(context)
                }

                freshClock.advance(Duration.ofSeconds(1))

                freshRateLimiter.check(context)
                freshRateLimiter.check(context)
            }

            it("10분 한도를 초과하면 1초 한도가 남아있어도 RateLimitExceededException 예외를 발생시킨다") {
                val freshClock = MutableClock(initialInstant)
                val freshRateLimiter = CaffeineRateLimiter(properties, freshClock)

                // 1초째: 2회
                freshRateLimiter.check(context)
                freshRateLimiter.check(context)
                freshClock.advance(Duration.ofSeconds(1))

                // 2초째: 2회 (누적 4회)
                freshRateLimiter.check(context)
                freshRateLimiter.check(context)
                freshClock.advance(Duration.ofSeconds(1))

                // 3초째: 1회 (누적 5회)
                freshRateLimiter.check(context)

                // 누적 6회째 시도 (10분 한도인 5회 초과)
                shouldThrow<RateLimitExceededException> {
                    freshRateLimiter.check(context)
                }
            }

            it("10분이 경과하면 10분 버킷이 초기화되어 다시 요청할 수 있다") {
                val freshClock = MutableClock(initialInstant)
                val freshRateLimiter = CaffeineRateLimiter(properties, freshClock)

                // 5회 요청
                repeat(5) {
                    freshRateLimiter.check(context)
                    freshClock.advance(Duration.ofSeconds(1))
                }

                // 6회째 실패
                shouldThrow<RateLimitExceededException> {
                    freshRateLimiter.check(context)
                }

                // 10분 진행
                freshClock.advance(Duration.ofMinutes(10))

                // 다시 정상 통과
                freshRateLimiter.check(context)
            }
        }
    })
