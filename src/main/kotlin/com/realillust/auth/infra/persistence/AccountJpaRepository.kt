package com.realillust.auth.infra.persistence

import com.realillust.auth.domain.Account
import com.realillust.auth.domain.AccountProvider
import org.springframework.data.jpa.repository.JpaRepository

interface AccountJpaRepository : JpaRepository<Account, Long> {
    fun findByProviderAndProviderAccountId(
        provider: AccountProvider,
        providerAccountId: String,
    ): Account?
}
