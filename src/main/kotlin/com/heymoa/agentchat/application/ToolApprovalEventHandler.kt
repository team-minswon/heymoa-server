package com.heymoa.agentchat.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.AgentChatMetrics
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 승인 이벤트 3종을 읽는다. **행을 만드는 것과 승인 row 를 건드리는 것이 갈라져 있다.**
 *
 * - [rowOf] — 정산과 히스토리 재구성이 **함께** 쓴다. 읽기만 한다
 * - [register] · [resolve] — 정산만 쓴다. 등록·확정의 단일 출처는 스트림 이벤트다(승인 API 204는 row 불변경)
 *
 * 파싱 실패와 필수 필드 누락은 warn 후 no-op 이다. 프레임 하나 때문에 정산이 통째로 죽으면 그
 * 턴의 답이 하나도 안 남는다.
 */
@Component
class ToolApprovalEventHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val objectMapper: ObjectMapper,
    private val metrics: AgentChatMetrics,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 이 프레임이 만드는 TOOL 행. 만들 것이 없으면 null.
     *
     * **정산과 히스토리 재구성이 같은 것을 부른다.** 한쪽만 고치면 정산 전에 보던 화면과
     * 새로고침한 화면이 갈리고, 그 어긋남은 오류를 안 낸다.
     *
     * `tool_approval_request` 는 행을 안 만든다 — 카드는 승인 row 지 메시지 행이 아니다.
     *
     * [requestedBy]가 함수인 이유: 이름 조회는 확정 프레임에만 필요한데 대부분의 구간에는 없다.
     */
    fun rowOf(chatId: String, requestedBy: () -> String, frame: StreamFrame, context: ToolContext): TurnRow.Tool? {
        val payload = parse(frame.name, frame.data) ?: return null
        return when (frame.name) {
            EVENT_APPROVAL_RESOLVED -> resolvedRow(chatId, requestedBy, payload, frame.at)
            EVENT_CALL_RESULT -> resultRow(chatId, payload, context, frame.at)
            else -> null
        }
    }

    /** 이 프레임이 가리키는 승인. 필수 필드라 없으면 그 프레임은 어차피 행을 안 만든다. */
    fun approvalIdOf(frame: StreamFrame): String? = parse(frame.name, frame.data)?.text("approvalId")

    /**
     * 승인 카드를 row 로 세운다. 새로 등록했으면 approvalId 를, 필드 누락·계약 위반·중복이면 null 을
     * 돌려준다 — 부르는 쪽이 그 값으로 「카드를 세웠나」를 판정한다.
     *
     * **인자는 `tool_call_start` 에서 온다.** `tool_approval_request` 에는 안 실린다 — 같은 값이
     * 두 프레임에 나가면 어느 쪽이 정본인지 흐려지고, `toolCallId` 가 둘을 잇는다.
     *
     * **스트림이 끝났다고 만료시키지 않는다.** 1차 스트림이 승인 카드로 **정상 종료**하므로,
     * 끝날 때 잔존 PENDING 을 걷으면 방금 만든 카드를 스스로 죽인다 (APP-487).
     */
    @Transactional
    fun register(
        chatId: String,
        turnId: String,
        requestedByUserId: String,
        frame: StreamFrame,
        context: ToolContext,
    ): String? {
        val payload = parse(frame.name, frame.data) ?: return null
        val approvalId = payload.text("approvalId")
        val tool = payload.text("tool")
        if (approvalId == null || tool == null) {
            log.warn("tool_approval_request 필수 필드 누락 — 무시: chatId={}", chatId)
            return null
        }
        val args = payload.text("toolCallId")?.let { context.args[it] }
        val approval = runCatching {
            ToolApproval.create(approvalId, chatId, turnId, requestedByUserId, tool, payload.text("summary"), args)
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
                log.warn("승인 등록 중 노트가 사라짐 — 무시: chatId={}, approvalId={}", chatId, approvalId)
                false
            }
        return approvalId.takeIf { registered }
    }

    /**
     * 승인 row 를 확정한다. **행은 안 만든다** — 그 일은 [rowOf] 가 한다.
     *
     * **[rowOf] 보다 나중에 불러야 한다.** 여기서 상태가 먼저 바뀌면 [rowOf] 가 재수신으로 보고
     * 행을 건너뛴다. 정산이 그 순서를 지킨다.
     */
    @Transactional
    fun resolve(chatId: String, frame: StreamFrame) {
        val payload = parse(frame.name, frame.data) ?: return
        val approvalId = payload.text("approvalId") ?: return
        val decision = decisionOf(chatId, payload) ?: return
        val approval = approvalOf(chatId, approvalId) ?: return
        if (approval.resolved) return
        val now = clock.instant()
        approval.resolve(decision, now)
        // 대기 시간은 확정된 건에서만 잰다. row 가 없는 경로(재시작으로 등록 유실)는 시작 시각을
        // 모르므로 추정하지 않는다 — 0으로 채우면 분포가 왼쪽으로 무너진다.
        //
        // **커밋 뒤에 기록한다.** 정산은 승인 등록이 실패하면 통째로 롤백한다. 여기서 바로 세면
        // 롤백된 승인까지 확정 표본으로 남아, 관측을 믿게 하려고 넣은 지표가 스스로 거짓말을 한다.
        recordAfterCommit(decision, Duration.between(approval.createdAt, now))
    }

    /**
     * 턴 전체에서 모은 `toolCallId` 별 부속. **구간이 아니라 턴 전체를 본다** — 재개 구간에는
     * `tool_call_start` 가 안 오므로 앞 구간을 봐야 결과의 도구 이름이 나온다.
     */
    fun contextOf(chatId: String, frames: List<StreamFrame>, segment: List<StreamFrame>): ToolContext {
        val tool = mutableMapOf<String, String>()
        val args = mutableMapOf<String, String>()
        val label = mutableMapOf<String, String>()
        val target = mutableMapOf<String, ScopeRef>()
        frames.filter { it.name in TOOL_CALL_ID_SOURCE_EVENTS }.forEach { frame ->
            extractToolCallId(frame.name, frame.data)?.let { (id, value) -> tool[id] = value }
            extractArgs(frame.name, frame.data)?.let { (id, value) -> args[id] = value }
            extractLabel(frame.name, frame.data)?.let { (id, value) -> label[id] = value }
            extractTarget(frame.name, frame.data)?.let { (id, value) -> target[id] = value }
        }
        return ToolContext(tool, args, label, target, fallbackToolOf(chatId, frames, segment))
    }

    /**
     * 재개 구간의 결과가 귀속될 도구. 그 구간을 연 카드의 도구다.
     *
     * 카드 프레임이 먼저다. **그런데 없을 수 있다** — 승인 대기에는 상한이 없는데 스트림 TTL 은
     * 600초라, 10분 넘게 기다린 승인은 앞 구간이 통째로 걷힌 뒤에 재개된다. 그때는 재개를 연
     * `tool_approval_resolved` 가 가리키는 승인 row 를 본다. 그 row 는 TTL 과 무관하다.
     *
     * **스트림에서 못 찾을 때만 DB 를 본다.** 대부분의 구간에는 카드가 있다.
     */
    private fun fallbackToolOf(chatId: String, frames: List<StreamFrame>, segment: List<StreamFrame>): String? =
        frames.lastOrNull { it.name == EVENT_APPROVAL_REQUEST && it !in segment }
            ?.let { extractToolCallId(it.name, it.data)?.second }
            ?: segment.firstOrNull { it.name == EVENT_APPROVAL_RESOLVED }
                ?.let { parse(it.name, it.data)?.text("approvalId") }
                ?.let { approvalOf(chatId, it)?.tool }

    /**
     * tool_call_start/tool_approval_request 수신 시 스트림-스코프 맵(toolCallId→tool)을 채우는 용도 —
     * DB 접근 없음, 트랜잭션 불필요. 둘 다 payload에 toolCallId·tool을 필수로 갖는다.
     */
    fun extractToolCallId(eventName: String, dataJson: String): Pair<String, String>? {
        val payload = parse(eventName, dataJson) ?: return null
        val toolCallId = payload.text("toolCallId") ?: return null
        val tool = payload.text("tool") ?: return null
        return toolCallId to tool
    }

    /**
     * `tool_call_start` 가 나른 인자를 그대로 꺼낸다. **해석하지 않는다** — 객체 하나를 통째로
     * 문자열로 들고 있다가 승인 행에 굳힌다.
     *
     * 선 위에서 인자를 나르는 것은 이 프레임 **하나뿐**이라, 승인 등록은 `toolCallId` 로 여기
     * 담긴 값을 찾는다.
     */
    fun extractArgs(eventName: String, dataJson: String): Pair<String, String>? {
        if (eventName != EVENT_CALL_START) return null
        val payload = parse(eventName, dataJson) ?: return null
        val toolCallId = payload.text("toolCallId") ?: return null
        val args = payload.path("args").takeIf { it.isObject } ?: return null
        return toolCallId to args.toString()
    }

    /** 이 단계가 향한 곳. `query` 는 버린다 — id 가 없어 링크가 안 되고, 질의 글자는 이미 라벨에 있다. */
    fun extractTarget(eventName: String, dataJson: String): Pair<String, ScopeRef>? {
        if (eventName != EVENT_CALL_START) return null
        val payload = parse(eventName, dataJson) ?: return null
        val toolCallId = payload.text("toolCallId") ?: return null
        val target = payload.path("target").takeIf { it.isObject } ?: return null
        val kind = when (target.path("kind").asText()) {
            "note" -> ScopeRefKind.NOTE
            "project" -> ScopeRefKind.PROJECT
            else -> return null
        }
        val id = target.path("id").takeIf { it.isTextual }?.asText()?.takeIf { it.isNotBlank() } ?: return null
        return toolCallId to ScopeRef(kind, id, null)
    }

    /**
     * `tool_call_start` 가 나른 **사람이 읽을 한 줄**을 꺼낸다(「회의록 읽기」).
     *
     * 화면이 도는 동안 보여 주는 글자가 이것이고, 턴이 끝나면 [resultRow] 가 굳힌 TOOL 행이 그
     * 자리를 대신한다. **둘이 다르면 사용자 눈에는 글자가 치환된다** — 그래서 여기서 들고 있다가
     * 결과에 할 말이 없을 때 그대로 쓴다.
     *
     * `summary` 는 계약상 optional 이라 없을 수 있다. 그때는 담지 않는다 — 빈 문자열을 담으면
     * [resultRow] 의 `?:` 사슬이 그것을 값으로 보고 status 문구까지 못 간다.
     */
    fun extractLabel(eventName: String, dataJson: String): Pair<String, String>? {
        if (eventName != EVENT_CALL_START) return null
        val payload = parse(eventName, dataJson) ?: return null
        val toolCallId = payload.text("toolCallId") ?: return null
        val label = payload.text("summary")?.takeIf { it.isNotBlank() } ?: return null
        return toolCallId to label
    }

    /**
     * 확정 행의 글자. **쓰는 쪽과 읽는 쪽이 같은 문구를 내야** 새로고침에서 글자가 안 바뀐다.
     *
     * 이미 확정된 승인의 재수신이면 행을 안 만든다 — 그 행은 확정한 정산이 이미 넣었다.
     * row 가 아예 없는 것(재시작으로 등록 유실)은 다르다. 기록은 남긴다.
     */
    private fun resolvedRow(chatId: String, requestedBy: () -> String, payload: JsonNode, at: Instant): TurnRow.Tool? {
        val approvalId = payload.text("approvalId")
        val decision = decisionOf(chatId, payload)
        if (approvalId == null || decision == null) {
            log.warn("tool_approval_resolved 필수 필드 누락 — 무시: chatId={}", chatId)
            return null
        }
        val approval = approvalOf(chatId, approvalId)
        if (approval != null && approval.resolved) {
            log.warn("이미 확정된 승인의 resolved 재수신 — 무시: chatId={}, approvalId={}", chatId, approvalId)
            return null
        }
        if (approval == null) {
            log.warn("tool_approval_resolved 인데 승인 row 가 없음 — 행만 만듭니다: chatId={}, approvalId={}", chatId, approvalId)
        }
        val verb = if (decision == ToolApprovalStatus.APPROVED) "승인" else "거절"
        return TurnRow.Tool(
            content = "${requestedBy()}님이 $verb" + (approval?.summary?.let { " → $it" } ?: ""),
            tool = approval?.tool ?: UNKNOWN_TOOL,
            decision = decision.name,
            status = null,
            url = null,
            refs = null,
            at = at,
        )
    }

    private fun resultRow(chatId: String, payload: JsonNode, context: ToolContext, at: Instant): TurnRow.Tool? {
        val status = payload.text("status")
        if (status == null) {
            log.warn("tool_call_result 필수 필드 누락 — 무시: chatId={}", chatId)
            return null
        }
        val toolCallId = payload.text("toolCallId")
        // ★ **끝났다고 화면의 글자가 바뀌면 안 된다.** 도는 동안 서 있던 것은 `tool_call_start` 의
        // 한 줄(「회의록 읽기」)인데, 히스토리로 넘어가면 이 행이 그 자리를 대신한다. 여기서 다른
        // 문구를 지어내면 사용자 눈에는 **읽던 글자가 딴것으로 치환된다.**
        //
        // 조회 도구의 result 에는 summary 가 **안 실린다** — ai 가 모델용 덤프를 걷은 뒤로 그것이
        // 조회의 기본 경로다. 결과가 할 말이 있으면(쓰기 도구) 그쪽이 이긴다.
        val content = payload.text("summary")
            ?: toolCallId?.let { context.label[it] }
            ?: if (status == "success") "도구 실행 성공" else "도구 실행 실패"
        // 계약상 `toolCallId` 로 `tool_call_start`(조회 도구)나 `tool_approval_request`(쓰기 도구)와
        // 짝을 이룬다. **재개 구간에는 `tool_call_start` 가 안 온다** — 정상 재개 시퀀스가
        // `tool_approval_resolved` → `tool_call_result` 라 맵이 비어 있다. 그때 쓰는 것이
        // `fallbackTool` 이고, 그 구간을 연 카드의 도구 이름이다.
        return TurnRow.Tool(
            content = content,
            tool = toolCallId?.let { context.tool[it] } ?: context.fallbackTool ?: UNKNOWN_TOOL,
            decision = null,
            status = status,
            url = payload.text("url"),
            refs = toolCallId?.let { context.target[it] }?.let { listOf(it) },
            at = at,
        )
    }

    private fun approvalOf(chatId: String, approvalId: String): ToolApproval? =
        toolApprovalRepository.findById(approvalId)?.takeIf { it.chatId == chatId }

    private fun decisionOf(chatId: String, payload: JsonNode): ToolApprovalStatus? = payload.text("decision")
        ?.let { runCatching { ToolApprovalStatus.valueOf(it) }.getOrNull() }
        ?.takeIf { it == ToolApprovalStatus.APPROVED || it == ToolApprovalStatus.REJECTED }
        ?: run {
            log.warn("tool_approval_resolved 의 decision 이 계약 밖 — 무시: chatId={}", chatId)
            null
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

    /** 사람이 답을 끝낸 승인. `RESOLVING` 은 중계가 도는 중이라 아직 아니다. */
    private val ToolApproval.resolved: Boolean
        get() = status == ToolApprovalStatus.APPROVED || status == ToolApprovalStatus.REJECTED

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

/** [ToolApprovalEventHandler.contextOf] 가 턴 전체에서 걷어 온 것. 행을 만드는 쪽이 이것만 들면 된다. */
data class ToolContext(
    val tool: Map<String, String>,
    val args: Map<String, String>,
    val label: Map<String, String>,
    val target: Map<String, ScopeRef>,
    /** 재개 구간의 결과가 귀속될 도구. 그 구간을 연 카드의 도구다. */
    val fallbackTool: String?,
) {
    companion object {
        val EMPTY = ToolContext(emptyMap(), emptyMap(), emptyMap(), emptyMap(), null)
    }
}
