package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import org.springframework.data.jpa.repository.JpaRepository

interface AccountJpaRepository : JpaRepository<Account, Long> {
    fun findByProviderAndAccountId(provider: AccountProvider, accountId: String): Account?
}
