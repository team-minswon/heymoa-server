package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.Account
import org.springframework.data.jpa.repository.JpaRepository

interface AccountJpaRepository : JpaRepository<Account, Long> {
    fun findByProviderIdAndAccountId(providerId: String, accountId: String): Account?
}
