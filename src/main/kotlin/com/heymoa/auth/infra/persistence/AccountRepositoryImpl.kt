package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.AccountRepository
import com.heymoa.auth.domain.Account
import org.springframework.stereotype.Repository

@Repository
class AccountRepositoryImpl(private val accountJpaRepository: AccountJpaRepository) : AccountRepository {

    override fun save(account: Account): Account = accountJpaRepository.save(account)

    override fun findByProviderIdAndAccountId(providerId: String, accountId: String): Account? =
        accountJpaRepository.findByProviderIdAndAccountId(providerId, accountId)
}
