package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.io.Serializable

/**
 * 승인 실행 기록 한 행의 JPA 매핑입니다. 행은 전부 조건부 INSERT·UPDATE(`AgentApprovalExecutionJpaRepository`)가
 * 쓰고 이 엔티티는 읽기만 하므로 `from`·`reflect` 가 없습니다.
 */
@Entity
@Table(name = "agent_chat_approval_executions")
class AgentApprovalExecutionEntity(
    @EmbeddedId
    val id: Key,
    @Column(name = "status_code")
    val statusCode: Int?,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    val response: String?,
) : AuditableJpaEntity() {
    @Embeddable
    data class Key(
        @Column(name = "approval_id", length = 13, nullable = false)
        val approvalId: String,
        @Column(name = "item_key", length = 20, nullable = false)
        val itemKey: String,
    ) : Serializable

    fun toDomain(): AgentApprovalExecution = AgentApprovalExecution(id.approvalId, id.itemKey, statusCode, response)
}
