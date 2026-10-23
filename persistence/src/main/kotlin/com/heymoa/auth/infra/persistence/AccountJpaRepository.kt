package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.AccountProvider
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface AccountJpaRepository : JpaRepository<AccountEntity, String> {
    fun findByProviderAndAccountId(provider: AccountProvider, accountId: String): AccountEntity?

    @Modifying
    @Query(value = "DELETE FROM accounts WHERE user_id = :userId", nativeQuery = true)
    fun deleteAllByUserId(userId: String): Int
}
