package com.heymoa.proposal.domain

import com.heymoa.shared.domain.RelationKey
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

class RelationKeyTest :
    DescribeSpec({
        var sequence = 0L
        fun event(
            type: RelationEventType,
            source: String = "0K9GVJT2C4Q2A",
            revision: Long = 1,
            kind: String = "SUPPORTS",
        ) = RelationEvent.create(
            "0HZX2K7M9Q4AF",
            ++sequence,
            "0K9GVJT2C4Q2E",
            RelationEventDraft(
                type,
                RelationEventActor.AI,
                ProposalKey(source, revision),
                ProposalKey("0K9GVJT2C4Q2B", 1),
                kind,
                1,
                "뒷받침",
                null,
                null,
            ),
        )

        beforeEach { sequence = 0 }

        describe("원장 접기") {
            it("관계 키마다 마지막으로 열거나 닫은 사건이 정하고 이력 사건은 바꾸지 않는다") {
                val reopened = event(RelationEventType.ASSERTED, revision = 2)
                val events = listOf(
                    event(RelationEventType.ASSERTED),
                    event(RelationEventType.INVALIDATED),
                    reopened,
                    event(RelationEventType.FLAGGED),
                    event(RelationEventType.DIFF_FOR_REVIEW),
                )

                RelationEvent.open(events) shouldBe listOf(reopened)
            }

            it("닫힌 관계는 내지 않고 종류가 다르면 다른 관계다") {
                val other = event(RelationEventType.ASSERTED, kind = "CHALLENGES")
                val events = listOf(event(RelationEventType.ASSERTED), other, event(RelationEventType.WITHDRAWN))

                RelationEvent.open(events) shouldBe listOf(other)
                RelationEvent.open(listOf(event(RelationEventType.FLAGGED))).shouldBeEmpty()
            }
        }
    })
