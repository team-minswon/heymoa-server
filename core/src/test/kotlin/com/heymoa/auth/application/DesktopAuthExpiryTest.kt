package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.domain.DesktopAuthFlow
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
import com.heymoa.shared.infra.DesktopAuthProperties
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class DesktopAuthExpiryTest {
    private val deadline = Instant.parse("2026-10-05T00:00:00Z")
    private val repository = mockk<DesktopAuthFlowRepository>()
    private val sessions = mockk<IssueSessionHandler>()
    private val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
    private val state = "s".repeat(43)
    private fun handler(now: Instant) = DesktopAuthHandler(
        repository,
        DesktopAuthProperties(),
        Clock.fixed(now, ZoneOffset.UTC),
        sessions,
        mockk(),
        mockk(relaxed = true),
    )
    private fun flow() = DesktopAuthFlow.create(
        "ticket-hash",
        state,
        "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
        expiresAt = deadline,
    ).apply {
        launch()
        authenticate("user", DesktopAuthHandler.hash("code"))
    }

    @Test
    fun `만료 시각 바로 전의 올바른 교환은 세션을 발급한다`() {
        every { repository.findByCodeHashForUpdate(any()) } returns flow()
        every { repository.save(any()) } answers { firstArg() }
        every { sessions.issue("user", null, null) } returns OAuth2LoginResult("access", "refresh", "user")
        val result = handler(deadline.minusNanos(1)).exchange("code", state, verifier, null, null)
        assertThat(result.accessToken).isEqualTo("access")
        verify(exactly = 1) { sessions.issue("user", null, null) }
    }

    @Test
    fun `만료 시각과 같으면 code를 소비하거나 세션을 발급하지 않는다`() {
        val flow = flow()
        every { repository.findByCodeHashForUpdate(any()) } returns flow
        assertThatThrownBy { handler(deadline).exchange("code", state, verifier, null, null) }
            .isInstanceOf(InvalidDesktopAuthException::class.java)
        assertThat(flow.phase).isEqualTo("AUTHENTICATED")
        verify(exactly = 0) { sessions.issue(any(), any(), any()) }
    }
}
