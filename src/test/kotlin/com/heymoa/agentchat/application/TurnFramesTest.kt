package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

private fun frames(vararg names: String): List<StreamFrame> = names.mapIndexed { index, name ->
    val data = when (name) {
        "token" -> """{"delta":"t$index"}"""
        else -> "{}"
    }
    StreamFrame("${1735689600000 + index}-0", name, data)
}

class TurnFramesTest :
    DescribeSpec({
        describe("종료 판정") {
            it("message_end 는 COMPLETED") {
                TurnFrames.terminalStatusOf(frames("message_end").single()) shouldBe AgentChatTurnStatus.COMPLETED
            }
            it("error 는 FAILED") {
                TurnFrames.terminalStatusOf(frames("error").single()) shouldBe AgentChatTurnStatus.FAILED
            }
            it("tool_approval_request 는 WAITING_APPROVAL") {
                TurnFrames.terminalStatusOf(frames("tool_approval_request").single()) shouldBe
                    AgentChatTurnStatus.WAITING_APPROVAL
            }
            listOf(
                "message_start",
                "token",
                "thinking_delta",
                "tool_call_start",
                "tool_approval_resolved",
                "tool_call_result",
            ).forEach { name ->
                it("$name 은 아직 도는 턴이다") {
                    TurnFrames.terminalStatusOf(frames(name).single()).shouldBeNull()
                }
            }
        }

        describe("구간 계산") {
            it("카드가 없으면 전부다") {
                val all = frames("token", "token", "message_end")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.COMPLETED) shouldBe all
            }
            it("카드 하나, 꼬리가 카드면 처음부터 카드까지다") {
                val all = frames("thinking_delta", "tool_call_start", "tool_approval_request")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.WAITING_APPROVAL) shouldBe all
            }
            it("카드 하나, 꼬리가 message_end 면 카드 뒤부터 끝까지다") {
                val all =
                    frames("thinking_delta", "tool_approval_request", "tool_approval_resolved", "token", "message_end")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.COMPLETED) shouldBe all.drop(2)
            }
            it("카드 둘, 꼬리가 둘째 카드면 첫째 뒤부터 둘째까지다") {
                val all =
                    frames("tool_approval_request", "tool_approval_resolved", "thinking_delta", "tool_approval_request")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.WAITING_APPROVAL) shouldBe all.drop(1)
            }
            it("카드에서 취소하면 구간이 비어 있다") {
                val all = frames("token", "tool_approval_request")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.CANCELLED) shouldBe emptyList()
            }
        }

        describe("부분 답") {
            it("token 셋을 이어 붙인다") {
                TurnFrames.partialAnswerOf(frames("token", "thinking_delta", "token", "token")) shouldBe "t0t2t3"
            }
            it("공백만이면 null 이다") {
                val blank =
                    listOf(
                        StreamFrame("1-0", "token", """{"delta":"  "}"""),
                        StreamFrame("2-0", "token", """{"delta":""}"""),
                    )
                TurnFrames.partialAnswerOf(blank).shouldBeNull()
                TurnFrames.partialAnswerOf(emptyList()).shouldBeNull()
            }
            it("구간 밖 token 은 안 붙는다") {
                val all = frames("token", "tool_approval_request", "token")
                TurnFrames.partialAnswerOf(TurnFrames.segmentOf(all, AgentChatTurnStatus.CANCELLED)) shouldBe "t2"
            }
        }
    })
