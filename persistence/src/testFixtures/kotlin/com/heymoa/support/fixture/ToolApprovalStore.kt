package com.heymoa.support.fixture

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.infra.persistence.ToolApprovalEntity
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class ToolApprovalStore(private val approvalJpaRepository: ToolApprovalJpaRepository) {
    fun saveAndFlush(approval: ToolApproval): ToolApproval =
        approvalJpaRepository.saveAndFlush(ToolApprovalEntity.from(approval)).toDomain()

    fun findById(id: String): Optional<ToolApproval> = approvalJpaRepository.findById(id).map { it.toDomain() }

    fun findByIdOrNull(id: String): ToolApproval? = approvalJpaRepository.findByIdOrNull(id)?.toDomain()

    fun count(): Long = approvalJpaRepository.count()
}
