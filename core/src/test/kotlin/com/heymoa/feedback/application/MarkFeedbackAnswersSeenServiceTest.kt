package com.heymoa.feedback.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class MarkFeedbackAnswersSeenServiceTest :
    DescribeSpec({
        val repository = mockk<FeedbackRepository>()
        val service = MarkFeedbackAnswersSeenService(repository)

        it("내 답변을 읽음 처리하고 바뀐 개수를 돌려준다") {
            every { repository.markAnswersSeen("0HZX2K7M9Q4AA") } returns 2

            service("0HZX2K7M9Q4AA") shouldBe 2
        }
    })
