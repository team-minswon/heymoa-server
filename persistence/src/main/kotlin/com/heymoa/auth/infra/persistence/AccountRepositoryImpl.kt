package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.AccountRepository
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import org.springframework.stereotype.Repository

@Repository
class AccountRepositoryImpl(private val accountJpaRepository: AccountJpaRepository) : AccountRepository {
    override fun save(account: Account): Account =
        if (account.id != null) account else accountJpaRepository.save(AccountEntity.from(account)).toDomain()

    override fun findByProviderIdAndAccountId(provider: AccountProvider, accountId: String): Account? =
        accountJpaRepository.findByProviderAndAccountId(provider, accountId)?.toDomain()

    override fun deleteByUserId(userId: String): Int = accountJpaRepository.deleteAllByUserId(userId)
}
