package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.AccountProvider
import org.springframework.data.jpa.repository.JpaRepository

interface AccountJpaRepository : JpaRepository<AccountEntity, String> {
    fun findByProviderAndAccountId(provider: AccountProvider, accountId: String): AccountEntity?
}
