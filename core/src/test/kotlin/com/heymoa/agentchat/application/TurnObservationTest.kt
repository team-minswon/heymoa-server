package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.StreamFrame
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class TurnObservationTest :
    DescribeSpec({
        fun frame(ms: Long, name: String) = StreamFrame("$ms-0", name, "{}")
        fun at(ms: Long) = Instant.ofEpochMilli(ms)

        it("고정 진행 줄(thinking_delta)과 도구 시작은 내용이 아니다") {
            val events = listOf(
                AgentChatEvent.Other(frame(1, "message_start")),
                AgentChatEvent.ThinkingDelta(frame(2, "thinking_delta"), "정리 중"),
                AgentChatEvent.ToolCallStart(frame(3, "tool_call_start"), "t", "notes.read", null, null, null),
            )

            TurnObservation.of(events) shouldBe TurnObservation.Timings(null, null, null, false)
        }

        it("첫 내용은 token 또는 tool_call_result 중 먼저 온 것이고 첫 본문은 token 만이다") {
            val events = listOf(
                AgentChatEvent.CallResult(frame(10, "tool_call_result"), "t", "success", null, null),
                AgentChatEvent.Token(frame(20, "token"), "안녕"),
                AgentChatEvent.Token(frame(30, "token"), "하세요"),
                AgentChatEvent.MessageEnd(frame(40, "message_end"), "안녕하세요", emptyList()),
            )

            TurnObservation.of(events) shouldBe TurnObservation.Timings(at(10), at(20), at(30), false)
        }

        it("공백뿐인 token 은 내용이 아니다") {
            val events = listOf(
                AgentChatEvent.Token(frame(5, "token"), "\n "),
                AgentChatEvent.Token(frame(6, "token"), null),
            )

            TurnObservation.of(events) shouldBe TurnObservation.Timings(null, null, null, false)
        }

        it("승인 카드가 있으면 approvalSeen 이다") {
            val events = listOf(
                AgentChatEvent.Token(frame(5, "token"), "먼저"),
                AgentChatEvent.ApprovalRequest(frame(6, "tool_approval_request"), "a", "t", "tool", "요약"),
            )

            TurnObservation.of(events).approvalSeen shouldBe true
        }
    })
