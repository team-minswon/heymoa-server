package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import tools.jackson.module.kotlin.jacksonObjectMapper

private val parser = AgentChatEventParser(jacksonObjectMapper())

private fun frames(vararg names: String): List<StreamFrame> = names.mapIndexed { index, name ->
    val data = when (name) {
        "token" -> """{"delta":"t$index"}"""
        "message_end" -> """{"content":"답"}"""
        else -> "{}"
    }
    StreamFrame("${1735689600000 + index}-0", name, data)
}

private fun events(vararg names: String): List<AgentChatEvent> = parser.parse(frames(*names))

class TurnFramesTest :
    DescribeSpec({
        describe("시작 지연") {
            val created = java.time.Instant.ofEpochMilli(1735689600000)

            it("턴 행이 선 때부터 첫 프레임까지다") {
                TurnFrames.startDelayOf(frames("message_start", "token"), created) shouldBe
                    java.time.Duration.ZERO
                TurnFrames.startDelayOf(
                    listOf(StreamFrame("1735689600750-0", "message_start", "{}")),
                    created,
                ) shouldBe java.time.Duration.ofMillis(750)
            }

            it("프레임이 없으면 시작하지 못한 턴이라 재지 않는다") {
                TurnFrames.startDelayOf(emptyList(), created).shouldBeNull()
            }
        }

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

        describe("굳힐 결과") {
            fun tail(name: String, data: String = "{}") = parser.parse(StreamFrame("1-0", name, data))

            it("message_end 는 답과 근거를 든 완료다") {
                val outcome = TurnFrames.outcomeOf(
                    tail("message_end", """{"content":"답","refs":[{"kind":"note","id":"0HZX2K7M9Q4AF"}]}"""),
                    null,
                )
                outcome?.status shouldBe AgentChatTurnStatus.COMPLETED
                outcome?.content shouldBe "답"
                outcome?.refs?.single()?.id shouldBe "0HZX2K7M9Q4AF"
            }
            it("답이 빈 message_end 는 upstream 실패로 접는다") {
                TurnFrames.outcomeOf(tail("message_end", """{"content":"  "}"""), null) shouldBe
                    TurnOutcome(AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR)
            }
            it("error 는 upstream 실패다") {
                TurnFrames.outcomeOf(tail("error"), null) shouldBe
                    TurnOutcome(AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR)
            }
            it("error 의 code 가 SERVICE_RESTARTING 이면 서비스 재시작 실패다") {
                val outcome = TurnFrames.outcomeOf(tail("error", """{"code":"SERVICE_RESTARTING"}"""), null)
                outcome shouldBe TurnOutcome(AgentChatTurnStatus.FAILED, TurnFailureCode.SERVICE_RESTARTING)
                outcome?.metricLabel() shouldBe "service_restarting"
            }
            listOf(
                "모르는 코드" to """{"code":"LLM_PROVIDER_ERROR"}""",
                "소문자" to """{"code":"service_restarting"}""",
                "숫자 타입" to """{"code":123}""",
                "객체 타입" to """{"code":{"a":1}}""",
                "code 없음" to """{"message":"x"}""",
                "잘못된 JSON" to "not json",
            ).forEach { (name, data) ->
                it("error 의 $name 는 기존대로 upstream 실패다") {
                    val outcome = TurnFrames.outcomeOf(tail("error", data), null)
                    outcome shouldBe TurnOutcome(AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR)
                    outcome?.metricLabel() shouldBe "upstream_error"
                }
            }
            it("정해 준 상태는 error code 보다 우선한다") {
                TurnFrames.outcomeOf(tail("error", """{"code":"SERVICE_RESTARTING"}"""), Forced.Cancelled) shouldBe
                    TurnOutcome(AgentChatTurnStatus.CANCELLED)
            }
            it("카드는 승인 대기다") {
                TurnFrames.outcomeOf(tail("tool_approval_request"), null) shouldBe
                    TurnOutcome(AgentChatTurnStatus.WAITING_APPROVAL)
            }
            it("아직 도는 꼬리와 빈 스트림은 굳히지 않는다") {
                TurnFrames.outcomeOf(tail("token", """{"delta":"x"}"""), null).shouldBeNull()
                TurnFrames.outcomeOf(null, null).shouldBeNull()
            }
            it("정해 준 상태가 꼬리를 이긴다") {
                TurnFrames.outcomeOf(tail("message_end", """{"content":"답"}"""), Forced.Cancelled) shouldBe
                    TurnOutcome(AgentChatTurnStatus.CANCELLED)
                TurnFrames.outcomeOf(null, Forced.Failed(TurnFailureCode.TURN_TIMEOUT)) shouldBe
                    TurnOutcome(AgentChatTurnStatus.FAILED, TurnFailureCode.TURN_TIMEOUT)
            }
        }

        describe("구간 계산") {
            it("카드가 없으면 전부다") {
                val all = events("token", "token", "message_end")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.COMPLETED) shouldBe all
            }
            it("카드 하나, 꼬리가 카드면 처음부터 카드까지다") {
                val all = events("thinking_delta", "tool_call_start", "tool_approval_request")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.WAITING_APPROVAL) shouldBe all
            }
            it("카드 하나, 꼬리가 message_end 면 카드 뒤부터 끝까지다") {
                val all =
                    events("thinking_delta", "tool_approval_request", "tool_approval_resolved", "token", "message_end")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.COMPLETED) shouldBe all.drop(2)
            }
            it("카드 둘, 꼬리가 둘째 카드면 첫째 뒤부터 둘째까지다") {
                val all =
                    events("tool_approval_request", "tool_approval_resolved", "thinking_delta", "tool_approval_request")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.WAITING_APPROVAL) shouldBe all.drop(1)
            }
            it("카드에서 취소하면 구간이 비어 있다") {
                val all = events("token", "tool_approval_request")
                TurnFrames.segmentOf(all, AgentChatTurnStatus.CANCELLED) shouldBe emptyList()
            }
        }

        describe("부분 답") {
            it("token 셋을 이어 붙인다") {
                TurnFrames.partialAnswerOf(events("token", "thinking_delta", "token", "token")) shouldBe "t0t2t3"
            }
            it("공백만이면 null 이다") {
                val blank = parser.parse(
                    listOf(
                        StreamFrame("1-0", "token", """{"delta":"  "}"""),
                        StreamFrame("2-0", "token", """{"delta":""}"""),
                    ),
                )
                TurnFrames.partialAnswerOf(blank).shouldBeNull()
                TurnFrames.partialAnswerOf(emptyList()).shouldBeNull()
            }
            it("구간 밖 token 은 안 붙는다") {
                val all = events("token", "tool_approval_request", "token")
                TurnFrames.partialAnswerOf(TurnFrames.segmentOf(all, AgentChatTurnStatus.CANCELLED)) shouldBe "t2"
            }
        }

        describe("도는 턴의 재구성 계획") {
            it("프레임이 없으면 아무것도 없다") {
                TurnFrames.planLive(AgentChatTurnStatus.IN_PROGRESS, emptyList()) shouldBe LivePlan.None
                TurnFrames.planLive(AgentChatTurnStatus.WAITING_APPROVAL, emptyList()) shouldBe LivePlan.None
            }
            it("승인 대기는 행을 만들지 않고 마지막 카드를 커서로 준다") {
                val all = frames("token", "tool_approval_request", "tool_approval_resolved", "tool_approval_request")
                TurnFrames.planLive(AgentChatTurnStatus.WAITING_APPROVAL, all) shouldBe
                    LivePlan.CardOnly(all[3].id)
            }
            it("승인 대기인데 카드 프레임이 없으면 커서가 없다") {
                TurnFrames.planLive(AgentChatTurnStatus.WAITING_APPROVAL, frames("token")) shouldBe
                    LivePlan.CardOnly(null)
            }
            it("그 밖은 재구성하고 마지막 프레임을 커서로 준다") {
                val all = frames("message_start", "token", "token")
                TurnFrames.planLive(AgentChatTurnStatus.IN_PROGRESS, all) shouldBe LivePlan.Rebuild(all.last().id)
            }
        }
    })
