package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.SignupTicketRepository
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.SignupTicket
import com.heymoa.support.AbstractIntegrationTest
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant

@Transactional
class SignupTicketRepositoryIT(
    private val repository: SignupTicketRepository,
    private val entityManager: EntityManager,
) : AbstractIntegrationTest() {
    @Test
    fun `가입 티켓을 저장하고 digest로 조회한다`() {
        val saved = repository.save(ticket("a".repeat(64)))
        entityManager.flush()
        entityManager.clear()

        val found = repository.findByTokenDigest("a".repeat(64))

        assertThat(found?.id).isEqualTo(saved.id)
        assertThat(found?.provider).isEqualTo(AccountProvider.GOOGLE)
        assertThat(found?.providerAccountId).isEqualTo("google-sub")
    }

    @Test
    fun `같은 provider account 티켓은 잠금 조회 후 같은 행에서 회전한다`() {
        val saved = repository.save(ticket("a".repeat(64)))
        entityManager.flush()
        entityManager.clear()

        val locked = repository.findByProviderAndProviderAccountIdForUpdate(
            AccountProvider.GOOGLE,
            "google-sub",
        )
        requireNotNull(locked).rotate(
            email = "new@example.com",
            name = "새 이름",
            image = null,
            invitationId = null,
            newTokenDigest = "b".repeat(64),
            now = Instant.parse("2026-07-18T00:01:00Z"),
            ttl = Duration.ofMinutes(10),
        )
        entityManager.flush()
        entityManager.clear()

        assertThat(repository.findByTokenDigest("a".repeat(64))).isNull()
        assertThat(repository.findByTokenDigestForUpdate("b".repeat(64))?.id).isEqualTo(saved.id)
    }

    private fun ticket(digest: String): SignupTicket = SignupTicket.create(
        provider = AccountProvider.GOOGLE,
        providerAccountId = "google-sub",
        email = "user@example.com",
        name = "사용자",
        image = null,
        invitationId = null,
        tokenDigest = digest,
        now = Instant.parse("2026-07-18T00:00:00Z"),
        ttl = Duration.ofMinutes(10),
    )
}
