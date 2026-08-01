package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.ToolApproval
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class ToolApprovalRepositoryImpl(private val jpaRepository: ToolApprovalJpaRepository) : ToolApprovalRepository {
    @Transactional
    override fun insertIfAbsent(approval: ToolApproval): Boolean {
        val now = Instant.now()
        return jpaRepository.insertIfAbsent(
            approval.id,
            approval.chatId,
            approval.requestedByUserId,
            approval.tool,
            approval.summary,
            approval.status.name,
            now,
        ) > 0
    }

    override fun findById(id: String): ToolApproval? = jpaRepository.findByIdOrNull(id)

    @Transactional
    override fun expireIfPending(id: String): Boolean = jpaRepository.expireIfPending(id, Instant.now()) > 0

    @Transactional
    override fun expireStaleUnresolved(threshold: Instant): Int =
        jpaRepository.expireStaleUnresolved(threshold, Instant.now())

    @Transactional
    override fun claimForResolution(id: String, staleBefore: Instant): Boolean =
        jpaRepository.claimForResolution(id, staleBefore, Instant.now()) > 0

    @Transactional
    override fun deleteByNoteId(noteId: String): Int = jpaRepository.deleteByNoteId(noteId)
}
