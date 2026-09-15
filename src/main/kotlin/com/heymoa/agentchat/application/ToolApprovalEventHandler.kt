package com.heymoa.agentchat.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.agentchat.application.dto.StreamFrame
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
     * 이 이벤트로 새로 등록한 approvalId를 돌려준다(그 외에는 null).
     *
     * **스트림이 끝났다고 만료시키지 않는다.** 1차 스트림이 승인 카드로 **정상 종료**하므로,
     * 끝날 때 잔존 PENDING 을 걷으면 방금 만든 카드를 스스로 죽인다 (APP-487).
     */
    @Transactional
    fun handle(
        chatId: String,
        turnId: String,
        requestedByUserId: String,
        requestedBy: String,
        eventName: String,
        dataJson: String,
        toolCallIdToTool: Map<String, String>,
        toolCallIdToArgs: Map<String, String>,
        toolCallIdToLabel: Map<String, String>,
        toolCallIdToTarget: Map<String, ScopeRef>,
        fallbackTool: String? = null,
        appendTool: (
            content: String,
            toolName: String,
            decision: String?,
            status: String?,
            url: String?,
            refs: List<ScopeRef>?,
        ) -> Unit,
    ): String? {
        val payload = parse(eventName, dataJson) ?: return null
        if (eventName == EVENT_APPROVAL_REQUEST) {
            return register(chatId, turnId, requestedByUserId, payload, toolCallIdToArgs)
        }
        when (eventName) {
            EVENT_APPROVAL_RESOLVED -> resolveAndTee(chatId, requestedBy, payload, appendTool)

            EVENT_CALL_RESULT ->
                teeResult(
                    chatId,
                    payload,
                    toolCallIdToTool,
                    toolCallIdToLabel,
                    toolCallIdToTarget,
                    fallbackTool,
                    appendTool,
                )
        }
        return null
    }

    /**
     * [handle] 과 **같은 규칙으로 행만 만든다** — 등록도 확정도 계측도 없다. 도는 턴을 히스토리가
     * 재구성할 때 쓴다.
     *
     * `tool_approval_request` 는 여기서 아무것도 안 한다. 카드가 꼬리면 그 턴은 `WAITING_APPROVAL`
     * 이고, 그때는 정산이 이미 행을 넣어 두어 재구성이 돌지 않는다.
     */
    fun derive(
        chatId: String,
        requestedBy: String,
        eventName: String,
        dataJson: String,
        context: ToolContext,
        appendTool: (
            content: String,
            toolName: String,
            decision: String?,
            status: String?,
            url: String?,
            refs: List<ScopeRef>?,
        ) -> Unit,
    ) {
        val payload = parse(eventName, dataJson) ?: return
        when (eventName) {
            EVENT_APPROVAL_RESOLVED -> {
                val decision = decisionOf(chatId, payload) ?: return
                val row = payload.text("approvalId")
                    ?.let { toolApprovalRepository.findById(it) }
                    ?.takeIf { it.chatId == chatId }
                teeResolved(requestedBy, decision, row?.tool, row?.summary, appendTool)
            }

            EVENT_CALL_RESULT -> teeResult(
                chatId,
                payload,
                context.tool,
                context.label,
                context.target,
                context.fallbackTool,
                appendTool,
            )
        }
    }

    /**
     * 턴 전체에서 모은 `toolCallId` 별 부속. **구간이 아니라 턴 전체를 본다** — 재개 구간에는
     * `tool_call_start` 가 안 오므로 앞 구간을 봐야 결과의 도구 이름이 나온다.
     */
    fun contextOf(frames: List<StreamFrame>, segment: List<StreamFrame>): ToolContext {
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
        val fallbackTool = frames.lastOrNull { it.name == EVENT_APPROVAL_REQUEST && it !in segment }
            ?.let { extractToolCallId(it.name, it.data)?.second }
        return ToolContext(tool, args, label, target, fallbackTool)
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

    /**
     * `tool_call_start` 가 나른 **사람이 읽을 한 줄**을 꺼낸다(「회의록 읽기」).
     *
     * 화면이 도는 동안 보여 주는 글자가 이것이고, 턴이 끝나면 [teeResult] 가 굳힌 TOOL 행이
     * 그 자리를 대신한다. **둘이 다르면 사용자 눈에는 글자가 치환된다** — 그래서 여기서
     * 들고 있다가 결과에 할 말이 없을 때 그대로 쓴다.
     *
     * `summary` 는 계약상 optional 이라 없을 수 있다. 그때는 담지 않는다 — 빈 문자열을 담으면
     * [teeResult] 의 `?:` 사슬이 그것을 값으로 보고 status 문구까지 못 간다.
     */
    fun extractTarget(eventName: String, dataJson: String): Pair<String, ScopeRef>? {
        if (eventName != EVENT_CALL_START) return null
        val payload = parse(eventName, dataJson) ?: return null
        val toolCallId = payload.text("toolCallId") ?: return null
        val target = payload.path("target").takeIf { it.isObject } ?: return null
        // `query` 는 **버린다.** id 가 없어 링크가 안 되고, 질의 글자는 이미 라벨에 들어 있다
        // (「전사 검색 · "배포"」). 링크가 되는 것만 굳힌다.
        val kind = when (target.path("kind").asText()) {
            "note" -> ScopeRefKind.NOTE
            "project" -> ScopeRefKind.PROJECT
            else -> return null
        }
        val id = target.path("id").takeIf { it.isTextual }?.asText()?.takeIf { it.isNotBlank() } ?: return null
        return toolCallId to ScopeRef(kind, id, null)
    }

    fun extractLabel(eventName: String, dataJson: String): Pair<String, String>? {
        if (eventName != EVENT_CALL_START) return null
        val payload = parse(eventName, dataJson) ?: return null
        val toolCallId = payload.text("toolCallId") ?: return null
        val label = payload.text("summary")?.takeIf { it.isNotBlank() } ?: return null
        return toolCallId to label
    }

    /**
     * 새로 등록했으면 approvalId를, 필드 누락·계약 위반·중복이면 null을 돌려준다.
     *
     * **인자는 `tool_call_start` 에서 온다.** `tool_approval_request` 에는 안 실린다 — 같은 값이
     * 두 프레임에 나가면 어느 쪽이 정본인지 흐려지고, `toolCallId` 가 둘을 잇는다.
     */
    private fun register(
        chatId: String,
        turnId: String,
        requestedByUserId: String,
        payload: JsonNode,
        toolCallIdToArgs: Map<String, String>,
    ): String? {
        val approvalId = payload.text("approvalId")
        val tool = payload.text("tool")
        if (approvalId == null || tool == null) {
            log.warn("tool_approval_request 필수 필드 누락 — 무시: chatId={}", chatId)
            return null
        }
        val args = payload.text("toolCallId")?.let { toolCallIdToArgs[it] }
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
        appendTool: (String, String, String?, String?, String?, List<ScopeRef>?) -> Unit,
    ) {
        val approvalId = payload.text("approvalId")
        val decision = decisionOf(chatId, payload)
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
            // RESOLVING(승인 중계 진행 중)은 재수신이 아니라 정상 경로다.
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
        teeResolved(requestedBy, decision, row?.tool, row?.summary, appendTool)
    }

    /** 확정 행의 글자. 쓰는 쪽과 읽는 쪽이 **같은 문구**를 내야 새로고침에서 글자가 안 바뀐다. */
    private fun teeResolved(
        requestedBy: String,
        decision: ToolApprovalStatus,
        tool: String?,
        summary: String?,
        appendTool: (String, String, String?, String?, String?, List<ScopeRef>?) -> Unit,
    ) {
        val verb = if (decision == ToolApprovalStatus.APPROVED) "승인" else "거절"
        appendTool(
            "${requestedBy}님이 $verb" + (summary?.let { " → $it" } ?: ""),
            tool ?: UNKNOWN_TOOL,
            decision.name,
            null,
            null,
            null,
        )
    }

    private fun decisionOf(chatId: String, payload: JsonNode): ToolApprovalStatus? = payload.text("decision")
        ?.let { runCatching { ToolApprovalStatus.valueOf(it) }.getOrNull() }
        ?.takeIf { it == ToolApprovalStatus.APPROVED || it == ToolApprovalStatus.REJECTED }
        ?: run {
            log.warn("tool_approval_resolved 의 decision 이 계약 밖 — 무시: chatId={}", chatId)
            null
        }

    private fun teeResult(
        chatId: String,
        payload: JsonNode,
        toolCallIdToTool: Map<String, String>,
        toolCallIdToLabel: Map<String, String>,
        toolCallIdToTarget: Map<String, ScopeRef>,
        fallbackTool: String?,
        appendTool: (String, String, String?, String?, String?, List<ScopeRef>?) -> Unit,
    ) {
        val status = payload.text("status")
        if (status == null) {
            log.warn("tool_call_result 필수 필드 누락 — 무시: chatId={}", chatId)
            return
        }
        // ★ **끝났다고 화면의 글자가 바뀌면 안 된다.** 도는 동안 서 있던 것은
        // `tool_call_start` 의 한 줄(「회의록 읽기」)인데, 히스토리로 넘어가면 이 행이 그
        // 자리를 대신한다. 여기서 다른 문구를 지어내면 사용자 눈에는 **읽던 글자가 딴것으로
        // 치환된다.**
        //
        // 조회 도구의 result 에는 summary 가 **안 실린다** — ai 가 모델용 덤프를 걷은 뒤로
        // 그것이 조회의 기본 경로다. 결과가 할 말이 있으면(쓰기 도구) 그쪽이 이긴다. 그것도
        // 시작 라벨도 없을 때만 status 로 떨어진다.
        val content = payload.text("summary")
            ?: payload.text("toolCallId")?.let { toolCallIdToLabel[it] }
            ?: if (status == "success") "도구 실행 성공" else "도구 실행 실패"
        // tool_call_result는 계약상 toolCallId로 tool_call_start(조회 도구)/tool_approval_request(쓰기
        // 도구)와 짝을 이룬다 — relay가 그 두 이벤트 수신 시 채워 둔 스트림-스코프 맵에서 조회한다.
        // 짝이 안 잡히면(재시작 등으로 시작 이벤트를 못 받은 경우) unknown으로 fallback한다.
        // **재개 스트림에는 `tool_call_start` 가 안 온다.** 정상 재개 시퀀스는
        // `tool_approval_resolved` → `tool_call_result` 라, 맵이 비어 있어 매번 unknown 이 된다.
        // 그때 쓰는 것이 [fallbackTool] — 그 재개가 승인한 도구 이름이다.
        val toolCallId = payload.text("toolCallId")
        val toolName = toolCallId?.let { toolCallIdToTool[it] } ?: fallbackTool ?: UNKNOWN_TOOL
        // 이 단계가 향한 곳. 없으면 null 이고, 그때는 흐를 때도 칩이 없었다.
        val refs = toolCallId?.let { toolCallIdToTarget[it] }?.let { listOf(it) }
        appendTool(content, toolName, null, status, payload.text("url"), refs)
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

/** [ToolApprovalEventHandler.contextOf] 가 턴 전체에서 걷어 온 것. 행을 만드는 쪽이 이것만 들면 된다. */
data class ToolContext(
    val tool: Map<String, String>,
    val args: Map<String, String>,
    val label: Map<String, String>,
    val target: Map<String, ScopeRef>,
    /** 재개 구간의 결과가 귀속될 도구. 그 구간을 연 카드의 도구다. */
    val fallbackTool: String?,
)
