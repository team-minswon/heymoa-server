package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Repository
class ToolApprovalRepositoryImpl(private val jpaRepository: ToolApprovalJpaRepository, private val clock: Clock) :
    ToolApprovalRepository {
    /**
     * **`REQUIRES_NEW`다.** 노트 FK 위반이 날 수 있는데(삭제와의 경합), 호출부인
     * `ToolApprovalEventHandler.register`는 `@Transactional`이라 같은 트랜잭션에 얹으면 위반이
     * 그 트랜잭션까지 rollback-only로 만들어 커밋에서 `UnexpectedRollbackException`이 나고
     * SSE 중계가 끊긴다. 별도 커넥션·트랜잭션이라야 호출부가 잡고 이어갈 수 있다.
     *
     * 등록이 바깥과 따로 커밋되는 것은 문제되지 않는다 — PENDING 등록은 멱등이고, AI는 이미
     * 그 승인을 기다리고 있다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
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
    override fun claimForResolution(id: String): Boolean = jpaRepository.claimForResolution(id, clock.instant()) > 0

    @Transactional
    override fun releaseClaim(id: String): Boolean = jpaRepository.releaseClaim(id, clock.instant()) > 0
}
