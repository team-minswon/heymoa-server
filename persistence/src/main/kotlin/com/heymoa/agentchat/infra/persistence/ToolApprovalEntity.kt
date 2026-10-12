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

/**
 * 도구 승인 카드 한 행의 JPA 매핑이다. 규칙은 도메인 모델 [ToolApproval] 이 갖는다.
 *
 * id 는 AI 가 발급하는 approvalId 라 `@Tsid` 가 아니다. 행을 처음 넣는 것은 `ON CONFLICT DO NOTHING` 네이티브 INSERT
 * (`ToolApprovalJpaRepository.insertIfAbsent`)이고, 이 엔티티는 읽고 확정 값(`status`·`resolvedAt`)을 반영하는 데 쓴다.
 * `PENDING` ↔ `RESOLVING` 전이와 `decision`·`requestHash` 는 조건부 UPDATE 가 합니다.
 */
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

    /** claim 이 쓰고 되돌리기가 비웁니다. 조건부 UPDATE 만 쓰는 열이라 [reflect] 가 건드리지 않습니다. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20, insertable = false, updatable = false)
    var decision: ToolApprovalDecision? = null
        protected set

    /** 쓰기 가드의 `bindRequest` 만 쓰는 열이라 [reflect] 가 건드리지 않습니다. */
    @Column(name = "request_hash", length = ToolApproval.REQUEST_HASH_LENGTH, insertable = false, updatable = false)
    var requestHash: String? = null
        protected set

    @Column(name = "resolved_at")
    var resolvedAt: Instant? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. */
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
