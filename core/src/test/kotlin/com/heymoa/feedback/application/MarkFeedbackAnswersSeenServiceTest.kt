package com.heymoa.feedback.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class MarkFeedbackAnswersSeenServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-10-18T10:00:00Z")
        val repository = mockk<FeedbackRepository>()
        val service = MarkFeedbackAnswersSeenService(repository, Clock.fixed(now, ZoneOffset.UTC))

        it("내 답변을 지금 시각으로 읽음 처리하고 바뀐 개수를 돌려준다") {
            every { repository.markAnswersSeen("0HZX2K7M9Q4AA", now) } returns 2

            service("0HZX2K7M9Q4AA") shouldBe 2
        }
    })
