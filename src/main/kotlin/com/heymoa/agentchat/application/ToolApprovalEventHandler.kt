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
        appendTool: (content: String, toolName: String, decision: String?, status: String?, url: String?) -> Unit,
    ) {
        val payload = parse(eventName, dataJson) ?: return
        when (eventName) {
            EVENT_APPROVAL_REQUEST -> register(chatId, requestedByUserId, payload)
            EVENT_APPROVAL_RESOLVED -> resolveAndTee(chatId, requestedBy, payload, appendTool)
            EVENT_CALL_RESULT -> teeResult(chatId, payload, appendTool)
        }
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
        appendTool: (String, String, String?, String?, String?) -> Unit,
    ) {
        val status = payload.text("status")
        if (status == null) {
            log.warn("tool_call_result 필수 필드 누락 — 무시: chatId={}", chatId)
            return
        }
        val content = payload.text("summary")
            ?: if (status == "success") "도구 실행 성공" else "도구 실행 실패"
        // ponytail: result payload에는 tool 이름이 없다(계약). 스트림은 승인 1건씩 직렬 진행이므로 이 챗의
        // 최신 approval의 tool로 귀속한다 — toolCallId 정확 매핑이 필요해지면 approval row에 tool_call_id 추가.
        val toolName = toolApprovalRepository.findLatestByChatId(chatId)?.tool ?: UNKNOWN_TOOL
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
        const val EVENT_APPROVAL_REQUEST = "tool_approval_request"
        const val EVENT_APPROVAL_RESOLVED = "tool_approval_resolved"
        const val EVENT_CALL_RESULT = "tool_call_result"
        val APPROVAL_EVENTS = setOf(EVENT_APPROVAL_REQUEST, EVENT_APPROVAL_RESOLVED, EVENT_CALL_RESULT)
        private const val UNKNOWN_TOOL = "unknown"
    }
}
