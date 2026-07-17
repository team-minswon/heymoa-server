package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.AccountRepository
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import org.springframework.stereotype.Repository

@Repository
class AccountRepositoryImpl(private val accountJpaRepository: AccountJpaRepository) : AccountRepository {
    override fun save(account: Account): Account = accountJpaRepository.save(account)
    override fun findByProviderIdAndAccountId(provider: AccountProvider, accountId: String) =
        accountJpaRepository.findByProviderAndAccountId(provider, accountId)

    override fun existsByProviderIdAndAccountId(provider: AccountProvider, accountId: String): Boolean =
        accountJpaRepository.existsByProviderAndAccountId(provider, accountId)
}
