package com.heymoa.common.infra.persistence

import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.Session
import com.heymoa.auth.infra.persistence.AccountJpaRepository
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import java.time.Instant

class TsidEntityIntegrationTest(
    private val userJpaRepository: UserJpaRepository,
    private val accountJpaRepository: AccountJpaRepository,
    private val sessionJpaRepository: SessionJpaRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `엔티티를 저장하면 13자리 TSID 문자열 식별자가 생성된다`() {
        val user = userJpaRepository.save(
            User(
                name = "테스트 사용자",
                email = "tsid@example.com",
                image = null,
            ),
        )
        val userId = requireNotNull(user.id)

        val account = accountJpaRepository.save(
            Account(
                userId = userId,
                provider = AccountProvider.GOOGLE,
                accountId = "google-account-id",
            ),
        )
        val session = sessionJpaRepository.save(
            Session(
                userId = userId,
                token = "refresh-token-hash",
                expiresAt = Instant.parse("2030-01-01T00:00:00Z"),
            ),
        )

        user.id shouldNotBe null
        user.id?.length shouldBe 13
        account.id?.length shouldBe 13
        session.id?.length shouldBe 13
        account.userId shouldBe userId
        session.userId shouldBe userId
    }
}
