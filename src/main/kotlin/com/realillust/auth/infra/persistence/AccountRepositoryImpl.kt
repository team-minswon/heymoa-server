package com.realillust.auth.infra.persistence

import com.realillust.auth.application.AccountRepository
import com.realillust.auth.domain.Account
import com.realillust.auth.domain.AccountProvider
import org.springframework.stereotype.Repository

@Repository
class AccountRepositoryImpl(
    private val accountJpaRepository: AccountJpaRepository,
) : AccountRepository {

    override fun save(account: Account): Account {
        return accountJpaRepository.save(account)
    }

    override fun findByProviderAndProviderAccountId(
        provider: AccountProvider,
        providerAccountId: String,
    ): Account? {
        return accountJpaRepository.findByProviderAndProviderAccountId(provider, providerAccountId)
    }
}
