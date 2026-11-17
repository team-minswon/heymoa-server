package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

@Component
class ToolApprovals(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val metrics: AgentChatMetrics,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun register(
        chatId: String,
        turnId: String,
        requestedByUserId: String,
        card: AgentChatEvent.ApprovalRequest,
        context: ToolContext,
    ): String? {
        val approvalId = card.approvalId
        val tool = card.tool
        if (approvalId == null || tool == null) {
            log.warn("승인 카드 요청 프레임 무시: chatId={}, reason=invalid_payload", chatId)
            return null
        }
        val args = card.toolCallId?.let { context.args[it] }
        val approval = runCatching {
            ToolApproval.create(approvalId, chatId, turnId, requestedByUserId, tool, card.summary, args, card.card)
        }.onFailure {
            log.warn(
                "승인 카드 값 무시: chatId={}, approvalId={}, reason=invalid_contract, exception={}",
                chatId,
                approvalId,
                it.javaClass.simpleName,
            )
        }
            .getOrNull() ?: return null
        // FK 위반을 잡지 않습니다. 정산과 한 트랜잭션이라 잡아도 Postgres 가 이미 abort 한 트랜잭션입니다.
        if (!toolApprovalRepository.insertIfAbsent(approval)) {
            log.info("승인 카드 등록 건너뜀: chatId={}, approvalId={}, reason=not_inserted", chatId, approvalId)
            return null
        }
        return approvalId
    }

    fun isStanding(card: AgentChatEvent?): Boolean =
        (card as? AgentChatEvent.ApprovalRequest)?.approvalId?.let { toolApprovalRepository.findById(it) } != null

    @Transactional
    fun resolve(rows: List<TurnRow>, traffic: Traffic) {
        rows.forEach { row ->
            val (approvalId, decision) = (row as? TurnRow.Tool)?.resolves ?: return@forEach
            val approval = toolApprovalRepository.findById(approvalId)?.takeUnless { it.isResolved } ?: return@forEach
            val now = clock.instant()
            approval.resolve(decision, now)
            toolApprovalRepository.save(approval)
            val waited = Duration.between(approval.createdAt, now)
            afterCommit { metrics.approvalResolved(decision, waited, traffic) }
        }
    }
}
