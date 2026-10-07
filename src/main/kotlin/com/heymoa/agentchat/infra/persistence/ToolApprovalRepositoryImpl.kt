package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Repository
class ToolApprovalRepositoryImpl(private val jpaRepository: ToolApprovalJpaRepository, private val clock: Clock) :
    ToolApprovalRepository {
    /**
     * 정산과 한 트랜잭션이다(`REQUIRES_NEW` 가 아니다). `chat_id` FK 는 정산이 턴 행을 먼저 잠그므로
     * 대화 삭제가 커밋까지 기다린다. 따로 커밋하면 둘이 깨진다: 정산 트랜잭션 안에서 커넥션을 하나 더
     * 쥐어 풀이 SSE 펌프 수만큼 잠기고, 롤백된 정산이 남긴 승인 행 때문에 재시도가 전부 「중복」으로 죽는다.
     */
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
            approval.status.name,
            now,
        ) > 0
    }

    override fun findById(id: String): ToolApproval? = jpaRepository.findByIdOrNull(id)

    override fun findPendingByTurnId(turnId: String): ToolApproval? =
        jpaRepository.findFirstByTurnIdAndStatusOrderByCreatedAtDesc(turnId, ToolApprovalStatus.PENDING)

    @Transactional
    override fun claimForResolution(id: String, decision: String): Boolean =
        jpaRepository.claimForResolution(id, decision, clock.instant()) > 0

    @Transactional
    override fun releaseClaim(id: String): Boolean = jpaRepository.releaseClaim(id, clock.instant()) > 0

    @Transactional
    override fun bindRequest(id: String, requestHash: String): Boolean = jpaRepository.bindRequest(id, requestHash) > 0
}
