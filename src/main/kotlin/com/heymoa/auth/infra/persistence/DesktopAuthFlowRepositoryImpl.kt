package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.DesktopAuthFlowRepository
import com.heymoa.auth.domain.DesktopAuthFlow
import org.springframework.stereotype.Repository

@Repository
class DesktopAuthFlowRepositoryImpl(private val repository: DesktopAuthFlowJpaRepository) : DesktopAuthFlowRepository {
    override fun deleteExpired(now: java.time.Instant, batchSize: Int) = repository.deleteExpired(now, batchSize)
    override fun save(flow: DesktopAuthFlow) = repository.save(flow)
    override fun findByTicketHashForUpdate(hash: String) = repository.findByTicketHashForUpdate(hash)
    override fun findByCodeHashForUpdate(hash: String) = repository.findByCodeHashForUpdate(hash)
    override fun findByProviderStateHashForUpdate(hash: String) = repository.findByProviderStateHashForUpdate(hash)
}
