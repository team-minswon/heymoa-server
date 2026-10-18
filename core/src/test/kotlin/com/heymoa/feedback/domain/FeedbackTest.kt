package com.heymoa.feedback.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class FeedbackTest :
    DescribeSpec({
        val answeredAt = Instant.parse("2026-10-18T10:00:00Z")
        fun of(answeredAt: Instant?, seenAt: Instant?) = Feedback.restore(
            "0HZX2K7M9Q4AB",
            "0HZX2K7M9Q4AA",
            FeedbackKind.OTHER,
            "안녕하세요",
            answeredAt?.let { "답" },
            answeredAt,
            seenAt,
            Instant.EPOCH,
        )

        describe("답변을 읽었나는") {
            it("답이 없으면 false 다") { of(null, null).answerSeen shouldBe false }
            it("읽은 적 없으면 false 다") { of(answeredAt, null).answerSeen shouldBe false }
            it("답변 시각 이후에 읽었으면 true 다") { of(answeredAt, answeredAt).answerSeen shouldBe true }
            it("읽은 뒤 답이 고쳐졌으면 false 다") {
                of(answeredAt, answeredAt.minusSeconds(1)).answerSeen shouldBe false
            }
        }
    })
