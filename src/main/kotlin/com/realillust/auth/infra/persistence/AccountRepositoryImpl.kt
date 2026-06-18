package com.realillust.auth.infra.persistence

import com.realillust.auth.application.AccountRepository
import com.realillust.auth.domain.Account
import org.springframework.stereotype.Repository

@Repository
class AccountRepositoryImpl(
    private val accountJpaRepository: AccountJpaRepository,
) : AccountRepository {

    override fun save(account: Account): Account {
        return accountJpaRepository.save(account)
    }

    override fun findByProviderIdAndAccountId(
        providerId: String,
        accountId: String,
    ): Account? {
        return accountJpaRepository.findByProviderIdAndAccountId(providerId, accountId)
    }
}
