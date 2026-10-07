package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.DesktopAuthExpiredFlowPort
import com.heymoa.auth.domain.DesktopAuthFlow
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface DesktopAuthFlowJpaRepository :
    JpaRepository<DesktopAuthFlow, String>,
    DesktopAuthExpiredFlowPort {
    @Modifying
    @Query(
        value = "DELETE FROM desktop_auth_flows WHERE id IN " +
            "(SELECT id FROM desktop_auth_flows WHERE expires_at <= :now ORDER BY expires_at, id " +
            "LIMIT :batchSize FOR UPDATE SKIP LOCKED)",
        nativeQuery = true,
    )
    fun deleteExpired(now: java.time.Instant, batchSize: Int): Int

    @Query(value = "SELECT count(*) FROM desktop_auth_flows WHERE expires_at <= :now", nativeQuery = true)
    override fun countExpired(now: java.time.Instant): Long

    @Query(value = "SELECT min(expires_at) FROM desktop_auth_flows WHERE expires_at <= :now", nativeQuery = true)
    override fun oldestExpired(now: java.time.Instant): java.time.Instant?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from DesktopAuthFlow f where f.ticketHash = :hash")
    fun findByTicketHashForUpdate(hash: String): DesktopAuthFlow?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from DesktopAuthFlow f where f.codeHash = :hash")
    fun findByCodeHashForUpdate(hash: String): DesktopAuthFlow?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from DesktopAuthFlow f where f.providerStateHash = :hash")
    fun findByProviderStateHashForUpdate(hash: String): DesktopAuthFlow?
}
