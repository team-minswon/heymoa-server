package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock

@Repository
class ToolApprovalRepositoryImpl(
    private val jpaRepository: ToolApprovalJpaRepository,
    private val clock: Clock,
    private val objectMapper: ObjectMapper,
) : ToolApprovalRepository {
    @Transactional
    override fun insertIfAbsent(approval: ToolApproval): Boolean {
        val now = clock.instant()
        return jpaRepository.insertIfAbsent(
            approval.id,
            approval.chatId,
            approval.turnId,
            approval.requestedByUserId,
            approval.tool,
            approval.summary,
            approval.args,
            approval.card?.let(objectMapper::writeValueAsString),
            approval.status.name,
            now,
        ) > 0
    }

    override fun save(approval: ToolApproval): ToolApproval {
        val entity = requireNotNull(jpaRepository.findByIdOrNull(approval.id)) { "승인이 없습니다: id=${approval.id}" }
        entity.reflect(approval)
        return jpaRepository.save(entity).toDomain()
    }

    override fun findById(id: String): ToolApproval? = jpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findPendingByTurnId(turnId: String): ToolApproval? =
        jpaRepository.findFirstByTurnIdAndStatusOrderByCreatedAtDesc(turnId, ToolApprovalStatus.PENDING)?.toDomain()

    @Transactional
    override fun claimForResolution(id: String, decision: ToolApprovalDecision): Boolean =
        jpaRepository.claimForResolution(id, decision, clock.instant()) > 0

    @Transactional
    override fun releaseClaim(id: String): Boolean = jpaRepository.releaseClaim(id, clock.instant()) > 0

    @Transactional
    override fun bindRequest(id: String, requestHash: String): Boolean =
        jpaRepository.bindRequest(id, requestHash, clock.instant()) > 0
}
