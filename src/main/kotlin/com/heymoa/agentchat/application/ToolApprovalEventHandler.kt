package com.heymoa.agentchat.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.AgentChatMetrics
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Duration
import java.time.Instant

/**
 * 승인 이벤트 3종의 등록·확정·TOOL tee. 등록·확정의 단일 출처는 스트림 이벤트다(승인 API 204는 row 불변경).
 * relay는 이 핸들러를 **passthrough보다 먼저** 호출한다 — 파싱 실패·필수 필드 누락은 warn 후 no-op이라
 * 이벤트가 그대로 web으로 나가지만, appendTool(tee)이나 등록이 던지면 그 이벤트는 web에 닿지 않고
 * 중계가 끊긴다. 기록 없이 승인 카드만 띄워 놓고 눌렀을 때 404를 주는 것보다 낫다.
 */
@Component
class ToolApprovalEventHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val objectMapper: ObjectMapper,
    private val metrics: AgentChatMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 이 이벤트로 새로 등록한 approvalId를 돌려준다(그 외에는 null). 호출자(relay)가 스트림 스코프로
     * 모아 두었다가 종료 시 자기 것만 만료시킨다 — chatId 전체를 만료시키면 같은 챗의 다른 활성
     * 스트림이 등록한 승인까지 EXPIRED가 된다 — 한 대화에 동시 스트림을 막는 잠금이 없다.
     */
    @Transactional
    fun handle(
        chatId: String,
        requestedByUserId: String,
        requestedBy: String,
        eventName: String,
        dataJson: String,
        toolCallIdToTool: Map<String, String>,
        appendTool: (content: String, toolName: String, decision: String?, status: String?, url: String?) -> Unit,
    ): String? {
        val payload = parse(eventName, dataJson) ?: return null
        if (eventName == EVENT_APPROVAL_REQUEST) return register(chatId, requestedByUserId, payload)
        when (eventName) {
            EVENT_APPROVAL_RESOLVED -> resolveAndTee(chatId, requestedBy, payload, appendTool)
            EVENT_CALL_RESULT -> teeResult(chatId, payload, toolCallIdToTool, appendTool)
        }
        return null
    }

    /**
     * tool_call_start/tool_approval_request 수신 시 relay가 스트림-스코프 맵(toolCallId→tool)을
     * 채우는 용도 — DB 접근 없음, 트랜잭션 불필요. 둘 다 payload에 toolCallId·tool을 필수로 갖는다.
     */
    fun extractToolCallId(eventName: String, dataJson: String): Pair<String, String>? {
        val payload = parse(eventName, dataJson) ?: return null
        val toolCallId = payload.text("toolCallId") ?: return null
        val tool = payload.text("tool") ?: return null
        return toolCallId to tool
    }

    /**
     * relay 종료 시 그 스트림이 등록한 잔존 PENDING 정리 — 스트림이 죽으면 승인은 더 진행될 수 없다
     * (pendingApproval 영구 잔존 방지). 이미 확정된 건은 조건부 UPDATE라 건드리지 않는다.
     * RESOLVING은 승인 중계가 진행 중이라 만료 대상이 아니다 — 여기서 EXPIRED로 만들면 방금 claim한
     * 요청이 실행시킨 도구의 resolved tee와 경합한다. 잔존 RESOLVING은 watchdog이 상한 초과 시 치운다.
     *
     * **실제로 전이한 건수**를 돌려준다 — 등록해 둔 id 수가 아니다. 대부분은 이미 확정돼 no-op이라,
     * 둘을 구분하지 않으면 "스트림이 끝날 때마다 승인이 만료된다"로 잘못 읽힌다.
     */
    fun expirePending(approvalIds: Collection<String>): Int =
        approvalIds.count { toolApprovalRepository.expireIfPending(it) }

    /** 새로 등록했으면 approvalId를, 필드 누락·계약 위반·중복이면 null을 돌려준다. */
    private fun register(chatId: String, requestedByUserId: String, payload: JsonNode): String? {
        val approvalId = payload.text("approvalId")
        val tool = payload.text("tool")
        if (approvalId == null || tool == null) {
            log.warn("tool_approval_request 필수 필드 누락 — 무시: chatId={}", chatId)
            return null
        }
        val approval = runCatching {
            ToolApproval.create(approvalId, chatId, requestedByUserId, tool, payload.text("summary"))
        }.onFailure { log.warn("승인 등록 값이 계약을 벗어남 — 무시: chatId={}, approvalId={}", chatId, approvalId, it) }
            .getOrNull() ?: return null
        // 같은 approvalId 재수신은 무시한다(멱등) — 판정을 DB에 맡겨 동시 도착도 예외 없이 한 건만 남는다.
        //
        // 노트 FK 위반은 등록 실패로 다룬다: 채팅을 읽은 뒤 커밋 사이에 그 노트가 삭제된 경합이다.
        // **잡을 수 있는 이유는 등록이 REQUIRES_NEW라서다** — 이 메서드도 @Transactional이라
        // 같은 트랜잭션에 얹혔으면 위반이 여기까지 rollback-only로 만들어 커밋에서 터진다.
        val registered = runCatching { toolApprovalRepository.insertIfAbsent(approval) }
            .getOrElse { error ->
                if (error !is DataIntegrityViolationException) throw error
                log.warn(
                    "승인 등록 중 노트가 사라짐 — 무시: chatId={}, approvalId={}",
                    chatId,
                    approvalId,
                )
                false
            }
        return approvalId.takeIf { registered }
    }

    private fun resolveAndTee(
        chatId: String,
        requestedBy: String,
        payload: JsonNode,
        appendTool: (String, String, String?, String?, String?) -> Unit,
    ) {
        val approvalId = payload.text("approvalId")
        val decision = payload.text("decision")
            ?.let { runCatching { ToolApprovalStatus.valueOf(it) }.getOrNull() }
            ?.takeIf { it == ToolApprovalStatus.APPROVED || it == ToolApprovalStatus.REJECTED }
        if (approvalId == null || decision == null) {
            log.warn("tool_approval_resolved 필수 필드 누락 — 무시: chatId={}", chatId)
            return
        }
        val row = toolApprovalRepository.findById(approvalId)?.takeIf { it.chatId == chatId }
        if (row == null) {
            // 서버 재시작 등으로 등록이 유실된 경우 — 기록은 남긴다(tee만).
            // M1: row가 없으면 status 분기(PENDING 재수신 방지)를 못 타므로, 같은 resolved가 재수신될
            // 때마다(멱등 보장 없이) 매번 tee된다 — 희귀 경로(재시작 직후 재전송)라 감내한다.
            log.warn("tool_approval_resolved인데 승인 row가 없음 — tee만 수행: chatId={}, approvalId={}", chatId, approvalId)
        } else if (row.status == ToolApprovalStatus.APPROVED || row.status == ToolApprovalStatus.REJECTED) {
            // 재수신 — 이미 확정·tee됐으므로 중복 기록하지 않는다.
            // RESOLVING(승인 중계 진행 중)과 EXPIRED는 재수신이 아니다: 전자는 정상 경로, 후자는 만료
            // 직전에 성사된 승인이 watchdog보다 늦게 도착한 경우다. AI 이벤트가 권위이므로 추정 만료를
            // 덮어쓰고 기록도 남긴다.
            log.warn("이미 확정된 승인의 resolved 재수신 — 무시: chatId={}, approvalId={}", chatId, approvalId)
            return
        } else {
            row.resolve(decision)
            // 대기 시간은 확정된 건에서만 잰다. row가 없는 경로(재시작으로 등록 유실)는 시작
            // 시각을 모르므로 추정하지 않는다 — 0으로 채우면 분포가 왼쪽으로 무너진다.
            //
            // **커밋 뒤에 기록한다.** 이 메서드는 @Transactional이고 아래 appendTool(tee)이 아직
            // 남아 있다. 여기서 바로 세면 tee가 던져 롤백된 승인까지 확정 표본으로 남아, 관측을
            // 믿게 하려고 넣은 지표가 스스로 거짓말을 한다.
            recordAfterCommit(decision, Duration.between(row.createdAt, Instant.now()))
        }
        val verb = if (decision == ToolApprovalStatus.APPROVED) "승인" else "거절"
        val content = "${requestedBy}님이 $verb" + (row?.summary?.let { " → $it" } ?: "")
        appendTool(content, row?.tool ?: UNKNOWN_TOOL, decision.name, null, null)
    }

    private fun teeResult(
        chatId: String,
        payload: JsonNode,
        toolCallIdToTool: Map<String, String>,
        appendTool: (String, String, String?, String?, String?) -> Unit,
    ) {
        val status = payload.text("status")
        if (status == null) {
            log.warn("tool_call_result 필수 필드 누락 — 무시: chatId={}", chatId)
            return
        }
        val content = payload.text("summary")
            ?: if (status == "success") "도구 실행 성공" else "도구 실행 실패"
        // tool_call_result는 계약상 toolCallId로 tool_call_start(조회 도구)/tool_approval_request(쓰기
        // 도구)와 짝을 이룬다 — relay가 그 두 이벤트 수신 시 채워 둔 스트림-스코프 맵에서 조회한다.
        // 짝이 안 잡히면(재시작 등으로 시작 이벤트를 못 받은 경우) unknown으로 fallback한다.
        val toolCallId = payload.text("toolCallId")
        val toolName = toolCallId?.let { toolCallIdToTool[it] } ?: UNKNOWN_TOOL
        appendTool(content, toolName, null, status, payload.text("url"))
    }

    /**
     * 트랜잭션이 커밋된 뒤에만 계측한다. 동기화가 없는 상황(트랜잭션 밖 호출)에서는 그냥 기록한다 —
     * 롤백될 것이 없기 때문이다.
     */
    private fun recordAfterCommit(decision: ToolApprovalStatus, waited: Duration) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            metrics.approvalResolved(decision, waited)
            return
        }
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = metrics.approvalResolved(decision, waited)
            },
        )
    }

    private fun parse(eventName: String, dataJson: String): JsonNode? =
        runCatching { objectMapper.readTree(dataJson) }.getOrNull()?.takeIf { it.isObject }
            ?: run {
                log.warn("승인 이벤트 payload 파싱 실패 — 무시: event={}", eventName)
                null
            }

    private fun JsonNode.text(field: String): String? =
        path(field).takeIf { it.isTextual }?.asText()?.takeIf { it.isNotBlank() }

    companion object {
        const val EVENT_CALL_START = "tool_call_start"
        const val EVENT_APPROVAL_REQUEST = "tool_approval_request"
        const val EVENT_APPROVAL_RESOLVED = "tool_approval_resolved"
        const val EVENT_CALL_RESULT = "tool_call_result"
        val APPROVAL_EVENTS = setOf(EVENT_APPROVAL_REQUEST, EVENT_APPROVAL_RESOLVED, EVENT_CALL_RESULT)

        /** toolCallId→tool 맵을 채워야 하는 이벤트 — result 귀속의 근거. */
        val TOOL_CALL_ID_SOURCE_EVENTS = setOf(EVENT_CALL_START, EVENT_APPROVAL_REQUEST)
        private const val UNKNOWN_TOOL = "unknown"
    }
}
