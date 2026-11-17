package com.heymoa.agentchat.domain

import java.time.Instant

class ToolApproval private constructor(
    val id: String,
    val chatId: String,
    val turnId: String?,
    val requestedByUserId: String,
    val tool: String,
    val summary: String?,
    val args: String?,
    val card: ApprovalCard?,
    status: ToolApprovalStatus,
    val decision: ToolApprovalDecision?,
    val requestHash: String?,
    resolvedAt: Instant?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    var status: ToolApprovalStatus = status
        private set

    var resolvedAt: Instant? = resolvedAt
        private set

    init {
        require(tool.isNotBlank() && tool.length <= 100) { "도구 이름은 1~100자여야 합니다." }
    }

    val isResolved: Boolean
        get() = status == ToolApprovalStatus.APPROVED || status == ToolApprovalStatus.REJECTED

    val approvedForWrite: Boolean
        get() = status == ToolApprovalStatus.APPROVED ||
            (status == ToolApprovalStatus.RESOLVING && decision == ToolApprovalDecision.APPROVED)

    fun resolve(decision: ToolApprovalStatus, now: Instant) {
        val isValidDecision = decision == ToolApprovalStatus.APPROVED || decision == ToolApprovalStatus.REJECTED
        check(!isResolved && isValidDecision) {
            "PENDING·RESOLVING 상태에서만 APPROVED/REJECTED로 확정할 수 있습니다."
        }
        status = decision
        resolvedAt = now
    }

    companion object {
        const val REQUEST_HASH_ALGORITHM = "SHA-256"

        const val REQUEST_HASH_LENGTH = 64

        fun create(
            approvalId: String,
            chatId: String,
            turnId: String?,
            requestedByUserId: String,
            tool: String,
            summary: String?,
            args: String?,
            card: ApprovalCard? = null,
        ): ToolApproval = ToolApproval(
            approvalId,
            chatId,
            turnId,
            requestedByUserId,
            tool,
            summary,
            args,
            card,
            ToolApprovalStatus.PENDING,
            null,
            null,
            null,
            Instant.EPOCH,
            Instant.EPOCH,
        )

        fun restore(
            id: String,
            chatId: String,
            turnId: String?,
            requestedByUserId: String,
            tool: String,
            summary: String?,
            args: String?,
            status: ToolApprovalStatus,
            decision: ToolApprovalDecision?,
            requestHash: String?,
            resolvedAt: Instant?,
            createdAt: Instant,
            updatedAt: Instant,
            card: ApprovalCard? = null,
        ): ToolApproval = ToolApproval(
            id,
            chatId,
            turnId,
            requestedByUserId,
            tool,
            summary,
            args,
            card,
            status,
            decision,
            requestHash,
            resolvedAt,
            createdAt,
            updatedAt,
        )
    }
}
