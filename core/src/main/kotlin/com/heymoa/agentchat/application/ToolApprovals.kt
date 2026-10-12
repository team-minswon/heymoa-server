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

/**
 * 승인 row 의 등록과 확정. 정산만 부른다. 등록·확정의 단일 출처는 스트림 이벤트다 — 승인 API 는
 * claim 만 하고 row 를 확정하지 않는다.
 */
@Component
class ToolApprovals(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val metrics: AgentChatMetrics,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 승인 카드를 row 로 세운다. 새로 등록했으면 approvalId 를, 필드 누락·계약 위반·중복이면 null 을
     * 돌려준다 — 부르는 쪽이 그 값으로 「카드를 세웠나」를 판정한다.
     *
     * 인자는 카드가 아니라 `tool_call_start` 에서 온다. 둘을 `toolCallId` 가 잇는다.
     *
     * 스트림이 끝났다고 만료시키지 않는다. 1차 스트림이 승인 카드로 정상 종료하므로, 끝날 때 남은
     * PENDING 을 걷으면 방금 만든 카드를 스스로 죽인다.
     */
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
            // 계약 밖 값이다. 예외 메시지에 도구 이름과 요약 같은 원문이 실릴 수 있어 이름만 남긴다.
            log.warn(
                "승인 카드 값 무시: chatId={}, approvalId={}, reason=invalid_contract, exception={}",
                chatId,
                approvalId,
                it.javaClass.simpleName,
            )
        }
            .getOrNull() ?: return null
        // 같은 approvalId 재수신과 동시 도착은 DB 가 한 건으로 거른다. 대화가 사라진 뒤의 등록도 0행이다.
        // FK 위반을 잡지 않는다 — 정산과 한 트랜잭션이라 잡아도 이미 abort 된 트랜잭션이다.
        if (!toolApprovalRepository.insertIfAbsent(approval)) {
            // 같은 approvalId 재수신, 사라진 대화, 정산끼리의 경합이다. 모두 예상된 0행이고 부르는 쪽이 정산을 되돌린다.
            log.info("승인 카드 등록 건너뜀: chatId={}, approvalId={}, reason=not_inserted", chatId, approvalId)
            return null
        }
        return approvalId
    }

    /** [card] 가 이미 등록된 승인 카드인가. 등록은 첫 정산이 하므로, 등록돼 있으면 그 카드로는 굳힐 것이 없다. */
    fun isStanding(card: AgentChatEvent?): Boolean =
        (card as? AgentChatEvent.ApprovalRequest)?.approvalId?.let { toolApprovalRepository.findById(it) } != null

    /**
     * [rows] 가 확정한 승인을 굳힌다. 행을 만들 때 아직 확정되지 않았던 승인만 행에 실려 오므로,
     * 행을 먼저 만들어야 여기를 부를 수 있다.
     *
     * 대기 시간은 커밋 뒤에 잰다. 정산은 승인 등록이 실패하면 통째로 롤백하는데, 여기서 바로 세면
     * 롤백된 확정까지 표본으로 남는다.
     */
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
