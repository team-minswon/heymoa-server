package com.heymoa.auth.application

import com.heymoa.auth.application.dto.AuthSessionResult
import com.heymoa.user.application.UserDao
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Called
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.dao.QueryTimeoutException
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException

class GetAuthSessionServiceTest :
    DescribeSpec({
        val decoder = mockk<JwtDecoder>()
        val dao = mockk<UserDao>()
        val service = GetAuthSessionService(decoder, dao)
        fun jwt(subject: String) = Jwt.withTokenValue("access").header("alg", "HS256").subject(subject).build()

        beforeEach { clearMocks(decoder, dao) }

        it("access가 없는 방문은 refresh 존재만 후보로 사용하고 decoder와 DB를 읽지 않습니다") {
            service(null, null) shouldBe AuthSessionResult.Anonymous
            service(" ", " ") shouldBe AuthSessionResult.Anonymous
            service(null, "refresh") shouldBe AuthSessionResult.RefreshRequired
            verify {
                decoder wasNot Called
                dao wasNot Called
            }
        }

        it("입력 오류와 만료는 갱신 쿠키의 존재에 따라 상태를 구분합니다") {
            every { decoder.decode("invalid") } throws BadJwtException("invalid input")
            service("invalid", null) shouldBe AuthSessionResult.Anonymous
            service("invalid", "refresh") shouldBe AuthSessionResult.RefreshRequired
            verify { dao wasNot Called }
        }

        it("유효 토큰은 실제 계정 정보를 반환합니다") {
            val user = CurrentUserInfoProjection("user", "이름", "user@example.com", null)
            every { decoder.decode("access") } returns jwt("user")
            every { dao.findCurrentUserInfo("user") } returns user
            service("access", null) shouldBe AuthSessionResult.Authenticated(user)
        }

        it("삭제된 계정은 refresh 쿠키가 있어도 익명입니다") {
            every { decoder.decode("access") } returns jwt("deleted")
            every { dao.findCurrentUserInfo("deleted") } returns null
            service("access", "refresh") shouldBe AuthSessionResult.Anonymous
        }

        it("빈 subject는 인증 권한을 주지 않고 DB 조회도 하지 않습니다") {
            every { decoder.decode("access") } returns jwt(" ")
            service("access", "refresh") shouldBe AuthSessionResult.RefreshRequired
            verify { dao wasNot Called }
        }

        it("decoder 인프라 실패는 익명 성공으로 숨기지 않습니다") {
            every { decoder.decode("access") } throws JwtException("key infrastructure unavailable")
            shouldThrow<JwtException> { service("access", "refresh") }
        }

        it("사용자 DB 장애도 정상 익명으로 숨기지 않습니다") {
            every { decoder.decode("access") } returns jwt("user")
            every { dao.findCurrentUserInfo("user") } throws QueryTimeoutException("database unavailable")
            shouldThrow<QueryTimeoutException> { service("access", "refresh") }
        }
    })
