package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.RelayLeasePort
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Component

@Component
class PostgresAdvisoryRelayLease(private val entityManager: EntityManager) : RelayLeasePort {
    override fun <T> tryHold(block: () -> T): T? {
        val acquired = entityManager
            .createNativeQuery("SELECT pg_try_advisory_xact_lock(:key)")
            .setParameter("key", RELAY_LOCK_KEY)
            .singleResult as Boolean
        return if (acquired) block() else null
    }

    private companion object {
        const val RELAY_LOCK_KEY = 459L
    }
}
