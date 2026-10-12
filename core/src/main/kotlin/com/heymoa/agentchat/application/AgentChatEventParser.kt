package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventNames
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.MissingNode

/**
 * ai 가 쓴 프레임을 [AgentChatEvent] 로 읽는다. 스트림 payload 를 해석하는 곳은 여기 하나다.
 *
 * 아무것도 던지지 않는다. 계약이 어긋나도 중계와 정산은 계속돼야 한다 — 굳히기가 하나 비는 것보다
 * 답이 통째로 안 가는 쪽이 나쁘다. 대신 못 읽은 것은 WARN 으로 남긴다.
 *
 * 문자열 필드는 문자열 노드인지 먼저 본다. `asString()` 은 숫자·불리언을 "123"·"true" 로 바꿔 주고,
 * 그 값은 공백이 아니라 엔티티 불변식과 TSID 정규식까지 통과한다.
 */
@Component
class AgentChatEventParser(private val objectMapper: ObjectMapper) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun parse(frames: List<StreamFrame>): List<AgentChatEvent> = frames.map(::parse)

    fun parse(frame: StreamFrame): AgentChatEvent = when (frame.name) {
        AgentChatEventNames.THINKING_DELTA -> AgentChatEvent.ThinkingDelta(frame, payloadOf(frame).nonBlank("text"))

        AgentChatEventNames.TOKEN -> AgentChatEvent.Token(frame, payloadOf(frame).string("delta"))

        AgentChatEventNames.MESSAGE_END -> payloadOf(frame).let {
            AgentChatEvent.MessageEnd(frame, it.nonBlank("content"), refsOf(it.path("refs")))
        }

        AgentChatEventNames.TOOL_CALL_START -> payloadOf(frame).let {
            AgentChatEvent.ToolCallStart(
                frame,
                toolCallId = it.nonBlank("toolCallId"),
                tool = it.nonBlank("tool"),
                args = it.path("args").takeIf { args -> args.isObject }?.toString(),
                label = it.nonBlank("summary"),
                target = targetOf(it.path("target")),
            )
        }

        AgentChatEventNames.TOOL_APPROVAL_REQUEST -> payloadOf(frame).let {
            AgentChatEvent.ApprovalRequest(
                frame,
                approvalId = it.nonBlank("approvalId"),
                toolCallId = it.nonBlank("toolCallId"),
                tool = it.nonBlank("tool"),
                summary = it.nonBlank("summary"),
                card = cardOf(it.path("card")),
            )
        }

        AgentChatEventNames.TOOL_APPROVAL_RESOLVED -> payloadOf(frame).let {
            AgentChatEvent.ApprovalResolved(frame, it.nonBlank("approvalId"), decisionOf(it.nonBlank("decision")))
        }

        AgentChatEventNames.TOOL_CALL_RESULT -> payloadOf(frame).let {
            AgentChatEvent.CallResult(
                frame,
                toolCallId = it.nonBlank("toolCallId"),
                status = it.nonBlank("status"),
                summary = it.nonBlank("summary"),
                url = it.nonBlank("url"),
            )
        }

        AgentChatEventNames.ERROR -> AgentChatEvent.Error(
            frame,
            payloadOf(frame).string("code")?.takeIf(ERROR_CODE::matches),
        )

        else -> AgentChatEvent.Other(frame)
    }

    /** JSON 객체가 아니면 빈 노드다. 그 뒤 필드는 전부 없는 것으로 읽힌다. */
    private fun payloadOf(frame: StreamFrame): JsonNode =
        runCatching { objectMapper.readTree(frame.data) }.getOrNull()?.takeIf { it.isObject }
            ?: run {
                log.warn("이벤트 페이로드 무시: event={}, reason=invalid_payload", frame.name)
                MissingNode.getInstance()
            }

    private fun JsonNode.string(field: String): String? = path(field).takeIf { it.isString }?.asString()

    private fun JsonNode.nonBlank(field: String): String? = string(field)?.takeIf { it.isNotBlank() }

    /**
     * `tool_approval_request.card`. 없으면 null 이고, 모양이 계약 밖이면 카드를 통째로 버린다 — 반쪽 카드는 무엇을 승인하는지를
     * 잘못 말할 수 있다. 카드가 없어도 승인은 요약으로 묻고 정산은 그대로 간다. 내용은 사용자 데이터라 사유만 남긴다.
     */
    private fun cardOf(node: JsonNode): ApprovalCard? {
        if (node.isAbsent()) return null
        return runCatching { readCard(node) }.getOrElse {
            log.warn("승인 카드 내용 무시: reason=invalid_card")
            null
        }
    }

    /** 모르는 키는 버리고 아는 키만 옮긴다. 아는 키가 계약을 어기면 던진다. */
    private fun readCard(node: JsonNode): ApprovalCard {
        check(node.isObject)
        val body = node.path("body")
        val items = node.path("items")
        return ApprovalCard(
            title = node.requiredText("title"),
            target = node.optionalText("target"),
            warning = node.optionalText("warning"),
            fields = fieldsOf(node),
            body = if (body.isAbsent()) {
                null
            } else {
                ApprovalCard.Body(
                    body.requiredText("label"),
                    body.requiredText("text"),
                )
            },
            items = if (items.isAbsent()) {
                null
            } else {
                check(items.isArray)
                items.toList().map {
                    ApprovalCard.Item(it.requiredText("title"), it.optionalText("target"), fieldsOf(it))
                }
            },
        )
    }

    private fun fieldsOf(node: JsonNode): List<ApprovalCard.Field> {
        val fields = node.path("fields")
        check(fields.isArray)
        return fields.toList().map {
            ApprovalCard.Field(
                label = it.requiredText("label"),
                value = it.optionalText("value"),
                before = it.optionalText("before"),
                after = it.optionalText("after"),
                added = it.optionalTexts("added"),
                removed = it.optionalTexts("removed"),
                kept = it.optionalTexts("kept"),
            )
        }
    }

    private fun JsonNode.isAbsent(): Boolean = isMissingNode || isNull

    private fun JsonNode.requiredText(field: String): String = checkNotNull(nonBlank(field))

    /** 없거나 null 이면 null. 있는데 문자열이 아니면 던진다. */
    private fun JsonNode.optionalText(field: String): String? {
        val value = path(field)
        if (value.isAbsent()) return null
        check(value.isString)
        return value.asString()
    }

    /** 없거나 null 이면 null. 있는데 문자열 배열이 아니면 던진다. */
    private fun JsonNode.optionalTexts(field: String): List<String>? {
        val value = path(field)
        if (value.isAbsent()) return null
        check(value.isArray && value.all { it.isString })
        return value.toList().map { it.asString() }
    }

    private fun decisionOf(raw: String?): ToolApprovalStatus? = when (raw) {
        ToolApprovalStatus.APPROVED.name -> ToolApprovalStatus.APPROVED
        ToolApprovalStatus.REJECTED.name -> ToolApprovalStatus.REJECTED
        else -> null
    }

    /** 이 단계가 향한 곳. `query` 는 버린다 — id 가 없어 링크가 안 되고, 질의 글자는 이미 라벨에 있다. */
    private fun targetOf(target: JsonNode): ScopeRef? {
        if (!target.isObject) return null
        val kind = when (target.path("kind").asString()) {
            "note" -> ScopeRefKind.NOTE
            "project" -> ScopeRefKind.PROJECT
            else -> return null
        }
        return target.nonBlank("id")?.let { ScopeRef(kind, it, null) }
    }

    /**
     * `message_end.refs`. 에이전트가 실제로 본 회의록이다.
     *
     * 모르는 `kind` 는 버린다 — ai 가 종류를 늘려도 server 배포가 안 묶인다. 제목은 안 굳힌다 —
     * 조회할 때 지금 제목으로 덮는다.
     */
    private fun refsOf(node: JsonNode): List<ScopeRef> {
        if (node.isMissingNode || node.isNull) return emptyList()
        if (!node.isArray) {
            // 버린 것을 알리는 유일한 신호라 조용히 비우지 않는다. payload 원문은 안 싣는다.
            log.warn("메시지 종료 참조 무시: reason=not_array, nodeType={}", node.nodeType)
            return emptyList()
        }
        return node.mapNotNull(::refOf)
    }

    /** 우리가 public edge 라 여기서 안 거르면 ai 가 준 값이 공개 응답에 실린다. 외부 식별자는 13자리 TSID 다. */
    private fun refOf(each: JsonNode): ScopeRef? {
        val kind = ScopeRefKind.entries.firstOrNull {
            it.name.equals(each.path("kind").asString(null), ignoreCase = true)
        }
        val id = each.string("id")
        if (kind == null || id == null || !TSID.matches(id)) {
            log.warn("메시지 종료 참조 항목 무시: kind={}, idLength={}", each.path("kind").asString(null), id?.length)
            return null
        }
        return ScopeRef(kind, id)
    }

    private companion object {
        val ERROR_CODE = Regex("^[A-Z][A-Z0-9_]{0,63}$")
        val TSID = Regex("^[0-9A-HJKMNP-TV-Z]{13}$")
    }
}
