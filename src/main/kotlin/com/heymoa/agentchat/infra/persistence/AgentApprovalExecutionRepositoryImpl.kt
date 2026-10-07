package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentApprovalExecutionRepository
import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentApprovalExecutionId
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Repository
class AgentApprovalExecutionRepositoryImpl(
    private val jpaRepository: AgentApprovalExecutionJpaRepository,
    private val clock: Clock,
) : AgentApprovalExecutionRepository {
    override fun find(approvalId: String, itemKey: String): AgentApprovalExecution? =
        jpaRepository.findByIdOrNull(AgentApprovalExecutionId(approvalId, itemKey))

    @Transactional
    override fun claim(approvalId: String, itemKey: String): Boolean =
        jpaRepository.claim(approvalId, itemKey, clock.instant()) > 0

    @Transactional
    override fun complete(approvalId: String, itemKey: String, statusCode: Int, response: String) {
        val updated = jpaRepository.complete(approvalId, itemKey, statusCode, response, clock.instant())
        check(updated == 1) { "잡지 않은 실행 기록 키에 응답을 채우려 했습니다." }
    }

    @Transactional
    override fun insertIfAbsent(approvalId: String, itemKey: String, statusCode: Int, response: String): Boolean =
        jpaRepository.insertIfAbsent(approvalId, itemKey, statusCode, response, clock.instant()) > 0
}
