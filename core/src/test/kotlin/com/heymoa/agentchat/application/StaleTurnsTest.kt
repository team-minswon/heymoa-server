package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

private val THRESHOLD: Instant = Instant.ofEpochMilli(10_000)
private val BEFORE: Instant = THRESHOLD.minusMillis(1)
private val AFTER: Instant = THRESHOLD.plusMillis(1)

private fun frame(name: String, at: Instant) = StreamFrame("${at.toEpochMilli()}-0", name, "{}")

class StaleTurnsTest :
    DescribeSpec({
        describe("꼬리를 못 읽을 때의 타임아웃") {
            val inProgress = AgentChatTurnStatus.IN_PROGRESS

            it("마지막으로 본 때와 updated_at 둘 다 임계 이전이면 굳힌다") {
                StaleTurns.isUnreadTimeout(inProgress, BEFORE, BEFORE, THRESHOLD) shouldBe true
            }
            it("임계와 같은 시각은 아직 조용한 것이 아니다") {
                StaleTurns.isUnreadTimeout(inProgress, THRESHOLD, THRESHOLD, THRESHOLD) shouldBe false
            }
            it("본 적이 없으면 updated_at 만 쓴다") {
                StaleTurns.isUnreadTimeout(inProgress, null, BEFORE, THRESHOLD) shouldBe true
                StaleTurns.isUnreadTimeout(inProgress, null, AFTER, THRESHOLD) shouldBe false
            }
            it("updated_at 이 마지막으로 본 때보다 최근이면 updated_at 을 쓴다") {
                StaleTurns.isUnreadTimeout(inProgress, BEFORE, AFTER, THRESHOLD) shouldBe false
            }
            it("마지막으로 본 때가 최근이면 updated_at 이 오래돼도 굳히지 않는다") {
                StaleTurns.isUnreadTimeout(inProgress, AFTER, BEFORE, THRESHOLD) shouldBe false
            }
            it("승인 대기는 시간을 재지 않는다") {
                StaleTurns.isUnreadTimeout(AgentChatTurnStatus.WAITING_APPROVAL, BEFORE, BEFORE, THRESHOLD) shouldBe
                    false
            }
        }

        describe("꼬리가 정하는 정산") {
            val inProgress = AgentChatTurnStatus.IN_PROGRESS
            val card = frame("tool_approval_request", THRESHOLD)

            it("꼬리가 종료 프레임이고 지금 상태와 다르면 정산을 먼저 시도한다") {
                StaleTurns.settlesFirst(inProgress, frame("message_end", BEFORE), AFTER) shouldBe true
                StaleTurns.settlesFirst(inProgress, frame("error", BEFORE), AFTER) shouldBe true
            }
            it("디스패치 뒤에 온 승인 카드로 끝난 진행 중 턴은 정산을 먼저 시도한다") {
                StaleTurns.settlesFirst(inProgress, card, BEFORE) shouldBe true
                StaleTurns.settlesFirst(inProgress, card, THRESHOLD) shouldBe true
            }
            it("카드 뒤에 재개가 다시 연 턴은 ai 가 첫 프레임을 쓰기 전이라 정산하지 않는다") {
                StaleTurns.settlesFirst(inProgress, card, AFTER) shouldBe false
            }
            it("승인 대기 턴의 꼬리가 그 카드면 이미 굳은 것이다") {
                StaleTurns.settlesFirst(AgentChatTurnStatus.WAITING_APPROVAL, card, BEFORE) shouldBe false
            }
            it("꼬리가 없거나 아직 도는 프레임이면 정산하지 않는다") {
                StaleTurns.settlesFirst(inProgress, null, BEFORE) shouldBe false
                StaleTurns.settlesFirst(inProgress, frame("token", BEFORE), BEFORE) shouldBe false
            }
        }

        describe("꼬리를 읽었을 때의 타임아웃") {
            val inProgress = AgentChatTurnStatus.IN_PROGRESS

            it("꼬리와 updated_at 이 모두 임계 이전이면 굳히고 본 시각을 남긴다") {
                StaleTurns.stalenessOf(inProgress, frame("token", BEFORE), BEFORE.minusMillis(5), THRESHOLD) shouldBe
                    StaleTurns.Staleness(lastSeen = BEFORE, stale = true)
            }
            it("임계와 같은 시각은 굳히지 않는다") {
                StaleTurns.stalenessOf(inProgress, frame("token", THRESHOLD), BEFORE, THRESHOLD) shouldBe
                    StaleTurns.Staleness(lastSeen = THRESHOLD, stale = false)
            }
            it("updated_at 이 꼬리보다 최근이면 updated_at 을 본 시각으로 쓴다") {
                StaleTurns.stalenessOf(inProgress, frame("token", BEFORE), AFTER, THRESHOLD) shouldBe
                    StaleTurns.Staleness(lastSeen = AFTER, stale = false)
            }
            it("꼬리가 없으면 updated_at 만 쓴다") {
                StaleTurns.stalenessOf(inProgress, null, BEFORE, THRESHOLD) shouldBe
                    StaleTurns.Staleness(lastSeen = BEFORE, stale = true)
            }
            it("승인 대기는 타임아웃이 안 재지고 본 시각도 안 남긴다") {
                StaleTurns.stalenessOf(AgentChatTurnStatus.WAITING_APPROVAL, null, BEFORE, THRESHOLD) shouldBe
                    StaleTurns.Staleness(lastSeen = null, stale = false)
            }
            it("꼬리가 turn_failed 나 turn_cancelled 면 건너뛰고 본 시각도 안 남긴다") {
                StaleTurns.stalenessOf(inProgress, frame("turn_failed", BEFORE), BEFORE, THRESHOLD) shouldBe
                    StaleTurns.Staleness(lastSeen = null, stale = false)
                StaleTurns.stalenessOf(inProgress, frame("turn_cancelled", BEFORE), BEFORE, THRESHOLD) shouldBe
                    StaleTurns.Staleness(lastSeen = null, stale = false)
            }
        }
    })
