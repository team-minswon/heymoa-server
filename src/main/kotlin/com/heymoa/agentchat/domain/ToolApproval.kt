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
 * 공개 식별자라 `.claude/rules/api-contract.md` "외부 식별자는 TSID"에 따라 13자 TSID다. 다만 발급 주체가 AI라 서버가 생성하지 않으므로
 * @Tsid를 쓰지 않고 길이만 검증한다.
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
     * 이 승인이 되돌아갈 자리. **승인은 대화가 아니라 실행에 속한다** — 대화에만 매달면
     * 중지된 턴의 고아 카드가 **남의 턴을 재개시킨다.**
     *
     * nullable 인 것은 `V33` 전에 만들어진 행 때문이고 **백필하지 않는다.** 비어 있는 행은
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
     * 승인 카드가 「무엇을 승인하나」를 말하는 값. **서버는 해석하지 않는다** — 받아서 저장하고
     * 그대로 돌려준다. 안에 무엇이 들었든 화면에서는 글자다.
     *
     * 프레임이 아니라 행에 있는 이유는 **재진입**이다 — 카드를 띄운 채 나갔다 돌아오면 인자를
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

    @Column(name = "resolved_at")
    var resolvedAt: Instant? = null
        protected set

    init {
        require(id.length == 13) { "승인 ID는 13자리여야 합니다." }
        require(chatId.length == 13) { "채팅 ID는 13자리여야 합니다." }
        require(requestedByUserId.length == 13) { "요청자 ID는 13자리여야 합니다." }
        require(tool.isNotBlank() && tool.length <= 100) { "도구 이름은 1~100자여야 합니다." }
    }

    /**
     * 확정한다. `PENDING`·`RESOLVING` 에서만 간다 — 이미 `APPROVED`/`REJECTED` 면 재수신이므로
     * 호출자가 걸러낸다.
     *
     * **만료 상태가 없다.** 승인은 사람이 답할 때까지 살고, 답 없는 대기를 끝내는 것은 「중지」다
     * (APP-487).
     */
    fun resolve(decision: ToolApprovalStatus) {
        val isValidDecision = decision == ToolApprovalStatus.APPROVED || decision == ToolApprovalStatus.REJECTED
        val isResolvable = status != ToolApprovalStatus.APPROVED && status != ToolApprovalStatus.REJECTED
        check(isResolvable && isValidDecision) {
            "PENDING·RESOLVING 상태에서만 APPROVED/REJECTED로 확정할 수 있습니다."
        }
        status = decision
        resolvedAt = Instant.now()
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
