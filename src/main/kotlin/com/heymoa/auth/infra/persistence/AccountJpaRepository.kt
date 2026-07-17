package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import org.springframework.data.jpa.repository.JpaRepository

interface AccountJpaRepository : JpaRepository<Account, String> {
    fun findByProviderAndAccountId(provider: AccountProvider, accountId: String): Account?
    fun existsByProviderAndAccountId(provider: AccountProvider, accountId: String): Boolean
}
