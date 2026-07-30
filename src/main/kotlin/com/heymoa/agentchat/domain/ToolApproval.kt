package com.heymoa.agentchat.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

/**
 * id는 AI(에이전트 서버)가 발급하는 approvalId다. 승인 API path와 공유 챗봇 조회 응답에 노출되는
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
    @Column(name = "requested_by_user_id", length = 13, nullable = false)
    val requestedByUserId: String,
    @Column(length = 100, nullable = false)
    val tool: String,
    @Column(columnDefinition = "TEXT")
    val summary: String?,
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
     * AI가 보낸 tool_approval_resolved로 확정한다. PENDING뿐 아니라 **RESOLVING·EXPIRED에서도 허용**한다 —
     * RESOLVING은 승인 중계가 진행 중인 정상 경로이고, EXPIRED는 만료 직전에 승인이 성사돼 watchdog이
     * 먼저 바꾼 뒤 resolved가 도착한 경우다. AI 이벤트는 "도구가 실제로 실행됐다"는 권위 있는 사실이므로
     * 추정에 불과한 만료를 덮어써야 한다. 이미 APPROVED/REJECTED면 재수신이므로 호출자가 걸러낸다.
     */
    fun resolve(decision: ToolApprovalStatus) {
        val isValidDecision = decision == ToolApprovalStatus.APPROVED || decision == ToolApprovalStatus.REJECTED
        val isResolvable = status != ToolApprovalStatus.APPROVED && status != ToolApprovalStatus.REJECTED
        check(isResolvable && isValidDecision) {
            "PENDING·RESOLVING·EXPIRED 상태에서만 APPROVED/REJECTED로 확정할 수 있습니다."
        }
        status = decision
        resolvedAt = Instant.now()
    }

    // EXPIRED 전이는 엔티티 메서드가 아니라 ToolApprovalJpaRepository.expireIfPending의 조건부 UPDATE로
    // 한다 — 스트림의 동시 확정(resolved tee)과 last-write-wins가 생기지 않아야 하기 때문이다.

    companion object {
        /**
         * 승인 대기 상한. 계약(contracts/asyncapi-web-server.yml ToolApprovalRequest,
         * agent-chat-flow.md 승인 경계)이 300초로 못 박았다 — AI는 이보다 오래 대기하지 않으므로
         * 이 시간을 넘긴 PENDING은 재개할 interrupt가 없다고 보고 만료 취급한다(조회 제외·승인 404·정리).
         */
        val WAIT_TIMEOUT: Duration = Duration.ofSeconds(300)

        fun create(
            approvalId: String,
            chatId: String,
            requestedByUserId: String,
            tool: String,
            summary: String?,
        ): ToolApproval = ToolApproval(approvalId, chatId, requestedByUserId, tool, summary)
    }
}
