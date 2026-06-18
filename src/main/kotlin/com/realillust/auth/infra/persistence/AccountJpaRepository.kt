package com.realillust.auth.infra.persistence

import com.realillust.auth.domain.Account
import org.springframework.data.jpa.repository.JpaRepository

interface AccountJpaRepository : JpaRepository<Account, String> {
    fun findByProviderIdAndAccountId(
        providerId: String,
        accountId: String,
    ): Account?
}
