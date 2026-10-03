package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventNames
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.AgentChatMetrics
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import tools.jackson.module.kotlin.jacksonObjectMapper

class TurnSettleDecisionsTest :
    DescribeSpec({
        val mapper = jacksonObjectMapper()

        describe("지표 결과 라벨") {
            it("완료와 승인 대기와 취소는 상태 그대로 센다") {
                TurnOutcome(AgentChatTurnStatus.COMPLETED).metricLabel() shouldBe AgentChatMetrics.OUTCOME_COMPLETED
                TurnOutcome(AgentChatTurnStatus.WAITING_APPROVAL).metricLabel() shouldBe
                    AgentChatMetrics.OUTCOME_WAITING_APPROVAL
                TurnOutcome(AgentChatTurnStatus.CANCELLED).metricLabel() shouldBe AgentChatMetrics.OUTCOME_CANCELLED
            }

            it("상류 오류로 실패한 턴만 upstream_error 로 센다") {
                TurnOutcome(AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR).metricLabel() shouldBe
                    AgentChatMetrics.OUTCOME_UPSTREAM_ERROR
            }

            it("그 밖의 실패 코드는 failed 로 센다") {
                TurnFailureCode.entries
                    .filter { it != TurnFailureCode.UPSTREAM_ERROR && it != TurnFailureCode.SERVICE_RESTARTING }
                    .forEach {
                        TurnOutcome(AgentChatTurnStatus.FAILED, it).metricLabel() shouldBe
                            AgentChatMetrics.OUTCOME_FAILED
                    }
            }

            it("도는 중 상태가 들어와도 failed 로 센다") {
                TurnOutcome(AgentChatTurnStatus.IN_PROGRESS).metricLabel() shouldBe AgentChatMetrics.OUTCOME_FAILED
            }
        }

        describe("종료 프레임") {
            it("실패는 코드와 재시도 가능 여부를 실어 turn_failed 로 쓴다") {
                val code = TurnFailureCode.UPSTREAM_ERROR
                val (name, data) = TurnFrames.terminalFrameOf(
                    "t1",
                    TurnOutcome(AgentChatTurnStatus.FAILED, code),
                    mapper,
                )!!

                name shouldBe AgentChatEventNames.TURN_FAILED
                val node = mapper.readTree(data)
                node.size() shouldBe 3
                node["turnId"].asString() shouldBe "t1"
                node["code"].asString() shouldBe code.name
                node["retryable"].asBoolean() shouldBe code.retryable
            }

            it("취소는 turnId 만 실어 turn_cancelled 로 쓴다") {
                val (name, data) = TurnFrames.terminalFrameOf(
                    "t1",
                    TurnOutcome(AgentChatTurnStatus.CANCELLED),
                    mapper,
                )!!

                name shouldBe AgentChatEventNames.TURN_CANCELLED
                data shouldBe """{"turnId":"t1"}"""
            }

            it("완료와 승인 대기는 스트림이 이미 닫혀 있어 프레임을 쓰지 않는다") {
                TurnFrames.terminalFrameOf("t1", TurnOutcome(AgentChatTurnStatus.COMPLETED), mapper).shouldBeNull()
                TurnFrames.terminalFrameOf("t1", TurnOutcome(AgentChatTurnStatus.WAITING_APPROVAL), mapper)
                    .shouldBeNull()
            }

            it("실패인데 코드가 없으면 프로그래밍 오류로 던진다") {
                shouldThrow<IllegalArgumentException> {
                    TurnFrames.terminalFrameOf("t1", TurnOutcome(AgentChatTurnStatus.FAILED), mapper)
                }
            }
        }

        describe("답 선택") {
            val segment = listOf<AgentChatEvent>(AgentChatEvent.Token(StreamFrame("1-0", "token", "{}"), "부분"))

            it("완료는 message_end 의 본문을 쓴다") {
                TurnFrames.answerOf(TurnOutcome(AgentChatTurnStatus.COMPLETED, content = "전체"), segment) shouldBe "전체"
            }

            it("취소와 실패는 구간에 쌓인 토큰을 쓴다") {
                TurnFrames.answerOf(TurnOutcome(AgentChatTurnStatus.CANCELLED), segment) shouldBe "부분"
                TurnFrames.answerOf(
                    TurnOutcome(AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR),
                    segment,
                ) shouldBe "부분"
            }

            it("토큰이 없는 취소는 답 행을 만들지 않는다") {
                TurnFrames.answerOf(TurnOutcome(AgentChatTurnStatus.CANCELLED), emptyList()).shouldBeNull()
            }

            it("승인 대기는 토큰이 있어도 답 행을 만들지 않는다") {
                TurnFrames.answerOf(TurnOutcome(AgentChatTurnStatus.WAITING_APPROVAL), segment).shouldBeNull()
            }
        }
    })
