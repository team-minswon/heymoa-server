package com.realillust.auth.infra.persistence

import com.realillust.auth.application.SessionRepository
import com.realillust.auth.domain.Session
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class SessionRepositoryTest(
    private val userRepository: UserRepository,
    private val sessionRepository: SessionRepository,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {

    @Test
    fun `토큰으로 세션을 저장하고 조회한다`() {
        val user = userRepository.save(
            User(
                name = "Session User",
                email = "session-user@example.com",
                emailVerified = true,
                image = null,
            ),
        )
        val session = sessionRepository.save(
            Session(
                userId = user.id,
                token = "hashed-refresh-token",
                expiresAt = Instant.parse("2026-01-01T00:00:00Z"),
                ipAddress = "127.0.0.1",
                userAgent = "test-agent",
            ),
        )

        val found = sessionRepository.findByToken("hashed-refresh-token")
        val foundForUpdate = transactionTemplate.execute {
            sessionRepository.findByTokenForUpdate("hashed-refresh-token")
        }

        assertThat(found?.id).isEqualTo(session.id)
        assertThat(found?.userId).isEqualTo(user.id)
        assertThat(foundForUpdate?.id).isEqualTo(session.id)
    }
}
