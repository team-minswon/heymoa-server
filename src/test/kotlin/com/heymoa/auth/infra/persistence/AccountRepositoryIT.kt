package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.UserStore
import com.heymoa.user.domain.User
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException

class AccountRepositoryIT(private val accountJpaRepository: AccountJpaRepository, private val userStore: UserStore) :
    AbstractIntegrationTest() {
    @Test
    fun `같은 OAuth 제공자와 계정 식별자는 중복 저장할 수 없다`() {
        val firstUser = userStore.saveAndFlush(User.create("첫 사용자", "first-account@example.com", null))
        val secondUser = userStore.saveAndFlush(User.create("둘째 사용자", "second-account@example.com", null))
        accountJpaRepository.saveAndFlush(
            AccountEntity.from(
                Account.create(requireNotNull(firstUser.id), AccountProvider.GOOGLE, "duplicated-google-id"),
            ),
        )

        assertThatThrownBy {
            accountJpaRepository.saveAndFlush(
                AccountEntity.from(
                    Account.create(requireNotNull(secondUser.id), AccountProvider.GOOGLE, "duplicated-google-id"),
                ),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
