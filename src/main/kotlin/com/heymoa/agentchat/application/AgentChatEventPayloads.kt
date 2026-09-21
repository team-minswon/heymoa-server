package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * ai 가 낸 프레임에서 **우리가 굳혀야 할 값만** 꺼낸다.
 *
 * 릴레이는 변환 없이 통과시키는 것이 원칙이고, 읽는 것은 tee 에 필요한 자리뿐이다.
 * 그 자리를 함수마다 흩어 두면 파싱 실패 처리가 제각각이 되어, 한 곳은 조용히 넘기고
 * 다른 곳은 스트림을 끊는다.
 *
 * **승인 3종은 아직 [ToolApprovalEventHandler] 가 따로 읽는다.** 그쪽은 등록·확정까지 함께
 * 하므로 여기로 옮기려면 그 조율을 같이 옮겨야 한다 — 실패 로그만 같은 모양으로 맞춰 뒀다.
 *
 * **여기서는 아무것도 던지지 않는다.** 계약이 어긋나도 중계는 계속돼야 한다 — 굳히기가
 * 하나 비는 것보다 답이 통째로 안 가는 쪽이 나쁘다.
 */
@Component
class AgentChatEventPayloads(private val objectMapper: ObjectMapper) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * `thinking_delta.text`. 공백만 있는 델타는 행을 만들지 않는다 — 화면에 아무것도 안 뜬다.
     *
     * **원문 그대로 돌려준다.** 비었는지만 `isBlank` 로 보고 다듬지 않는다 — 다듬으면 선으로
     * 흐른 문장과 굳은 행이 달라져, 새로고침 전후로 문장 경계가 바뀐다.
     */
    fun thinkingText(dataJson: String): String? = parse(EVENT_THINKING_DELTA, dataJson)?.path("text")
        // **문자열 노드인지 먼저 본다.** `asString()` 은 숫자·불리언을 "123"·"true" 로
        // **바꿔서** 돌려주고, 그 문자열은 공백이 아니라 엔티티 불변식도 통과한다 —
        // 새로고침 뒤 가짜 문장이 과정 레일에 선다.
        // (Jackson 3 부터 `null` 노드는 "null" 이 아니라 "" 를 준다. 그래도 이 가드가 필요한 것은
        //  숫자·불리언 때문이다.)
        ?.takeIf { it.isString }
        ?.asString()
        ?.takeIf { it.isNotBlank() }

    /**
     * `message_end.content`. **`isNotBlank` 다** — 답변 행의 불변식이 `isNotBlank` 라 여기만
     * 느슨하면 공백 답이 정산 안에서 던져 턴이 굳지 못한다. 없거나 비면 null 이고 정산이 실패로 접는다.
     */
    fun content(dataJson: String): String? = parse(EVENT_MESSAGE_END, dataJson)?.path("content")
        ?.takeIf { it.isString }
        ?.asString()
        ?.takeIf { it.isNotBlank() }

    /**
     * `message_end.refs`. **에이전트가 실제로 본 회의록**이다.
     *
     * 모르는 `kind` 는 버린다 — ai 가 종류를 늘려도 server 배포가 안 묶이고, 화면이 못 그리는
     * 것을 굳혀 봐야 조회에서 「삭제됨」으로 접힐 뿐이다.
     *
     * **제목은 안 굳힌다.** 조회할 때 재검증이 지금 제목으로 덮으므로 여기 굳히면 아무도 안
     * 읽는 스냅샷이 남고, 그 사이 이름이 바뀌면 raw 행만 옛 제목을 든다.
     */
    fun refs(dataJson: String): List<ScopeRef> {
        val node = parse(EVENT_MESSAGE_END, dataJson)?.path("refs") ?: return emptyList()
        if (node.isMissingNode || node.isNull) return emptyList()
        if (!node.isArray) {
            // **조용히 비우지 않는다.** 이것이 넓힘의 유일한 알림이라, 없어진 것과 애초에
            // 없던 것이 화면에서 같아 보인다. payload 원문은 안 싣는다.
            log.warn("message_end.refs 가 배열이 아닙니다: type={}", node.nodeType)
            return emptyList()
        }
        return node.mapNotNull(::refOf)
    }

    /**
     * 항목 하나. **버린 것은 세어서 남긴다.**
     *
     * 우리가 public edge 라, 여기서 안 거르면 ai 가 준 값이 그대로 공개 응답에 실린다 —
     * 계약은 외부 식별자를 **13자리 TSID** 로 못박고 있다(`rules/api-contract`).
     */
    private fun refOf(each: JsonNode): ScopeRef? {
        val kind = kindOf(each.path("kind").asString(null))
        // **문자열 노드인지 먼저 본다.** `asString()` 은 숫자를 그대로 문자열로 바꿔서,
        // `1234567890123` 이 13자리를 채우고 정규식을 지나간다 — 타입을 어긴 값이 굳는다.
        val id = each.path("id").takeIf { it.isString }?.asString()
        if (kind == null || id == null || !TSID.matches(id)) {
            log.warn("message_end.refs 항목을 버립니다: kind={}, idLength={}", each.path("kind").asString(null), id?.length)
            return null
        }
        return ScopeRef(kind, id)
    }

    /** ai 는 소문자로 낸다(`note` · `project`). 우리 enum 은 대문자다. */
    private fun kindOf(raw: String?): ScopeRefKind? =
        ScopeRefKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }

    private fun parse(eventName: String, dataJson: String): JsonNode? =
        runCatching { objectMapper.readTree(dataJson) }.getOrNull()?.takeIf { it.isObject }
            ?: run {
                // **한쪽만 조용하면 안 된다.** 같은 종류의 upstream 깨짐인데 승인 쪽은 WARN 을
                // 남기고 여기는 0줄이면, 관측되는 것과 안 되는 것이 프레임 이름으로 갈린다.
                log.warn("이벤트 payload 파싱 실패 — 무시: event={}", eventName)
                null
            }

    companion object {
        /** Crockford Base32 13자리. 외부 식별자의 유일한 모양이다(`rules/api-contract`). */
        private val TSID = Regex("^[0-9A-HJKMNP-TV-Z]{13}$")
        private const val EVENT_THINKING_DELTA = "thinking_delta"
        private const val EVENT_MESSAGE_END = "message_end"
    }
}
