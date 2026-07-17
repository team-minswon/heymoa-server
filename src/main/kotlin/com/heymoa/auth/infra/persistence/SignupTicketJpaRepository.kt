package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.SignupTicket
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface SignupTicketJpaRepository : JpaRepository<SignupTicket, String> {
    fun findByTokenDigest(tokenDigest: String): SignupTicket?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from SignupTicket t where t.tokenDigest = :tokenDigest")
    fun findByTokenDigestForUpdate(tokenDigest: String): SignupTicket?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select t
        from SignupTicket t
        where t.provider = :provider
          and t.providerAccountId = :providerAccountId
        """,
    )
    fun findByProviderAndProviderAccountIdForUpdate(
        provider: AccountProvider,
        providerAccountId: String,
    ): SignupTicket?
}
