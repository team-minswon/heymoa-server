package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant

@Entity
@Table(name = "agent_chat_approvals")
class ToolApprovalEntity private constructor(
    @Id
    @Column(length = 13, nullable = false, updatable = false)
    val id: String,
    @Column(name = "chat_id", length = 13, nullable = false)
    val chatId: String,
    @Column(name = "turn_id", length = 13)
    val turnId: String?,
    @Column(name = "requested_by_user_id", length = 13, nullable = false)
    val requestedByUserId: String,
    @Column(length = 100, nullable = false)
    val tool: String,
    @Column(columnDefinition = "TEXT")
    val summary: String?,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    val args: String?,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    val card: ApprovalCard?,
) : AuditableJpaEntity() {
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: ToolApprovalStatus = ToolApprovalStatus.PENDING
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, insertable = false, updatable = false)
    var decision: ToolApprovalDecision? = null
        protected set

    @Column(name = "request_hash", length = ToolApproval.REQUEST_HASH_LENGTH, insertable = false, updatable = false)
    var requestHash: String? = null
        protected set

    @Column(name = "resolved_at")
    var resolvedAt: Instant? = null
        protected set

    fun reflect(approval: ToolApproval) {
        status = approval.status
        resolvedAt = approval.resolvedAt
    }

    fun toDomain(): ToolApproval = ToolApproval.restore(
        id = id,
        chatId = chatId,
        turnId = turnId,
        requestedByUserId = requestedByUserId,
        tool = tool,
        summary = summary,
        args = args,
        status = status,
        decision = decision,
        requestHash = requestHash,
        resolvedAt = resolvedAt,
        createdAt = createdAt,
        updatedAt = updatedAt,
        card = card,
    )

    companion object {
        fun from(approval: ToolApproval): ToolApprovalEntity = ToolApprovalEntity(
            approval.id,
            approval.chatId,
            approval.turnId,
            approval.requestedByUserId,
            approval.tool,
            approval.summary,
            approval.args,
            approval.card,
        ).also { it.reflect(approval) }
    }
}
