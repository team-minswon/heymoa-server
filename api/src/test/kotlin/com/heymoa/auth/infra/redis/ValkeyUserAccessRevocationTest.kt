package com.heymoa.auth.infra.redis

import ch.qos.logback.classic.Level
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.support.log.LogCapture
import com.heymoa.user.application.UserRepository
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import java.time.Duration

/** 이 판정은 인증 요청마다 지난다. Valkey 가 멎어도 판정은 맞아야 하고 요청이 밀리면 안 된다. */
class ValkeyUserAccessRevocationTest :
    DescribeSpec({
        fun properties() = mockk<AuthProperties> {
            every { accessToken.ttl } returns Duration.ofMinutes(30)
        }

        it("Valkey 읽기가 실패하면 DB 로 판정하고, 이어지는 요청은 Valkey 를 다시 묻지 않는다") {
            val redis = mockk<StringRedisTemplate> {
                every { opsForValue().get(any()) } throws RedisConnectionFailureException("down")
            }
            val users = mockk<UserRepository> {
                every { isActive("0HZX2K7M9Q4AB") } returns true
                every { isActive("0HZX2K7M9Q4AC") } returns false
            }
            val revocation = ValkeyUserAccessRevocation(redis, users, properties())

            LogCapture(ValkeyUserAccessRevocation::class).use { logs ->
                revocation.isRevoked("0HZX2K7M9Q4AB") shouldBe false
                revocation.isRevoked("0HZX2K7M9Q4AB") shouldBe false
                revocation.isRevoked("0HZX2K7M9Q4AC") shouldBe true

                verify(exactly = 1) { redis.opsForValue().get(any()) }
                logs.lines("접근 차단 판정 캐시 읽기 실패", Level.WARN) shouldHaveSize 1
            }
        }
    })
