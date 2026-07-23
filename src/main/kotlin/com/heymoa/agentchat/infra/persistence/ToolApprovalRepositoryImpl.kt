package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.ToolApproval
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class ToolApprovalRepositoryImpl(private val jpaRepository: ToolApprovalJpaRepository) : ToolApprovalRepository {
    override fun save(approval: ToolApproval): ToolApproval = jpaRepository.save(approval)

    override fun findById(id: String): ToolApproval? = jpaRepository.findByIdOrNull(id)

    @Transactional
    override fun expireIfPending(id: String): Boolean = jpaRepository.expireIfPending(id, Instant.now()) > 0

    @Transactional
    override fun expireStaleUnresolved(threshold: Instant): Int =
        jpaRepository.expireStaleUnresolved(threshold, Instant.now())

    @Transactional
    override fun claimForResolution(id: String): Boolean = jpaRepository.claimForResolution(id, Instant.now()) > 0

    @Transactional
    override fun releaseClaim(id: String) {
        jpaRepository.releaseClaim(id, Instant.now())
    }
}
