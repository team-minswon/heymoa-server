package com.heymoa.agentchat.domain

import com.heymoa.common.infra.persistence.AuditableEntity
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
 * id는 AI(에이전트 서버)가 발급하는 approvalId다. 승인 API path와 히스토리 응답에 노출되는
 * 공개 식별자이고, 발급 주체가 AI라 서버가 채번하지 않는다 — 그래서 `@Tsid` 를 안 쓴다.
 */
@Entity
@Table(name = "agent_chat_approvals")
class ToolApproval private constructor(
    @Id
    @Column(length = 13, nullable = false, updatable = false)
    val id: String,
    @Column(name = "chat_id", length = 13, nullable = false)
    val chatId: String,
    /**
     * 이 승인이 되돌아갈 자리. 승인은 대화가 아니라 실행에 속한다 — 대화에만 매달면
     * 중지된 턴의 고아 카드가 남의 턴을 재개시킨다.
     *
     * nullable 인 것은 `V33` 전에 만들어진 행 때문이고 백필하지 않는다. 비어 있는 행은
     * 되돌아갈 자리를 모르는 카드라 승인 게이트가 404 로 접는다.
     */
    @Column(name = "turn_id", length = 13)
    val turnId: String?,
    @Column(name = "requested_by_user_id", length = 13, nullable = false)
    val requestedByUserId: String,
    @Column(length = 100, nullable = false)
    val tool: String,
    @Column(columnDefinition = "TEXT")
    val summary: String?,
    /**
     * 승인 카드가 「무엇을 승인하나」를 말하는 값. 서버는 해석하지 않는다 — 받아서 저장하고
     * 그대로 돌려준다. 안에 무엇이 들었든 화면에서는 글자다.
     *
     * 프레임이 아니라 행에 있는 이유는 재진입이다 — 카드를 띄운 채 나갔다 돌아오면 인자를
     * 나른 `tool_call_start` 는 이미 버퍼에서 밀려났다.
     *
     * 인자 없는 도구와 옛 행은 비어 있고, 그때 카드는 요약만으로 묻는다.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    val args: String?,
) : AuditableEntity() {
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: ToolApprovalStatus = ToolApprovalStatus.PENDING
        protected set

    /**
     * 사람이 고른 답(`APPROVED`·`REJECTED`). claim 때 같이 쓴다 — 확정은 정산이 하므로 그 전의 `RESOLVING` 에서도
     * 무엇을 골랐는지 알 수 있다. claim 전과 옛 행은 비어 있다.
     */
    @Column(length = 20)
    var decision: String? = null
        protected set

    /**
     * 이 승인으로 처음 실행된 쓰기 요청의 지문. 승인 하나는 요청 하나만 허락하므로, 같은 승인으로 오는 다른 요청은 쓰기
     * 가드가 거절한다. 아직 실행된 쓰기가 없으면 비어 있다. 저장소의 조건부 UPDATE 만 쓴다.
     */
    @Column(name = "request_hash", length = 64)
    var requestHash: String? = null
        protected set

    @Column(name = "resolved_at")
    var resolvedAt: Instant? = null
        protected set

    init {
        require(tool.isNotBlank() && tool.length <= 100) { "도구 이름은 1~100자여야 합니다." }
    }

    /** 사람이 답을 끝낸 승인. `RESOLVING` 은 재개가 도는 중이라 아직 아니다. */
    val isResolved: Boolean
        get() = status == ToolApprovalStatus.APPROVED || status == ToolApprovalStatus.REJECTED

    /** 승인이 쓰기를 허락하는가. 재개 중(`RESOLVING`)이면 저장된 decision 이 승인일 때, 확정됐으면 `APPROVED` 일 때. */
    val approvedForWrite: Boolean
        get() = status == ToolApprovalStatus.APPROVED ||
            (status == ToolApprovalStatus.RESOLVING && decision == ToolApprovalStatus.APPROVED.name)

    /**
     * 확정한다. `PENDING`·`RESOLVING` 에서만 간다 — 이미 확정됐으면 재수신이므로 호출자가 걸러낸다.
     */
    fun resolve(decision: ToolApprovalStatus, now: Instant) {
        val isValidDecision = decision == ToolApprovalStatus.APPROVED || decision == ToolApprovalStatus.REJECTED
        check(!isResolved && isValidDecision) {
            "PENDING·RESOLVING 상태에서만 APPROVED/REJECTED로 확정할 수 있습니다."
        }
        status = decision
        resolvedAt = now
    }

    companion object {
        fun create(
            approvalId: String,
            chatId: String,
            turnId: String?,
            requestedByUserId: String,
            tool: String,
            summary: String?,
            args: String?,
        ): ToolApproval = ToolApproval(approvalId, chatId, turnId, requestedByUserId, tool, summary, args)
    }
}
