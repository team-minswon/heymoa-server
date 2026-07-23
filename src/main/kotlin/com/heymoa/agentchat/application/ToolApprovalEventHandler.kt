package com.heymoa.agentchat.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 승인 이벤트 3종의 등록·확정·TOOL tee. 등록·확정의 단일 출처는 스트림 이벤트다(승인 API 204는 row 불변경).
 * passthrough는 relay가 이미 내보냈으므로 파싱 실패·필수 필드 누락은 warn 후 no-op — 스트림을 죽이지 않는다.
 * 단 appendTool(tee)이 던지는 예외(회의 비활성 등)는 그대로 전파돼 중계를 끊는다 — ASSISTANT tee와 같은 규칙.
 */
@Component
class ToolApprovalEventHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val objectMapper: ObjectMapper,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun handle(
        chatId: String,
        requestedByUserId: String,
        requestedBy: String,
        eventName: String,
        dataJson: String,
        toolCallIdToTool: Map<String, String>,
        appendTool: (content: String, toolName: String, decision: String?, status: String?, url: String?) -> Unit,
    ) {
        val payload = parse(eventName, dataJson) ?: return
        when (eventName) {
            EVENT_APPROVAL_REQUEST -> register(chatId, requestedByUserId, payload)
            EVENT_APPROVAL_RESOLVED -> resolveAndTee(chatId, requestedBy, payload, appendTool)
            EVENT_CALL_RESULT -> teeResult(chatId, payload, toolCallIdToTool, appendTool)
        }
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

    /** relay 종료 시 잔존 PENDING 정리 — 스트림이 죽으면 승인은 더 진행될 수 없다(pendingApproval 영구 잔존 방지). */
    @Transactional
    fun expirePending(chatId: String) {
        toolApprovalRepository.findAllPendingByChatId(chatId).forEach { it.expire() }
    }

    private fun register(chatId: String, requestedByUserId: String, payload: JsonNode) {
        val approvalId = payload.text("approvalId")
        val tool = payload.text("tool")
        if (approvalId == null || tool == null) {
            log.warn("tool_approval_request 필수 필드 누락 — 무시: chatId={}", chatId)
            return
        }
        // 같은 approvalId 재수신은 무시한다(멱등) — upsert가 아니다.
        if (toolApprovalRepository.findById(approvalId) != null) return
        runCatching {
            toolApprovalRepository.save(
                ToolApproval.create(approvalId, chatId, requestedByUserId, tool, payload.text("summary")),
            )
        }.onFailure { log.warn("승인 등록 실패 — 무시: chatId={}, approvalId={}", chatId, approvalId, it) }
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
        } else if (row.status != ToolApprovalStatus.PENDING) {
            // 재수신 — 이미 확정·tee됐으므로 중복 기록하지 않는다.
            log.warn("이미 확정된 승인의 resolved 재수신 — 무시: chatId={}, approvalId={}", chatId, approvalId)
            return
        } else {
            row.resolve(decision)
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
