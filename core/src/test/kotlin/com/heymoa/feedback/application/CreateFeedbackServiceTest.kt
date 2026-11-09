package com.heymoa.feedback.application

import com.heymoa.feedback.application.exception.FeedbackRateLimitedException
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.support.log.LogCapture
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Instant

private const val USER_ID = "0HZX2K7M9Q4AA"

class CreateFeedbackServiceTest :
    DescribeSpec({
        val repository = mockk<FeedbackRepository>()
        val rateLimit = mockk<FeedbackRateLimitPort>()
        val service = CreateFeedbackService(repository, rateLimit)

        describe("문의를 접수하면") {
            it("앞뒤 공백을 지우고 저장한다") {
                val saved = slot<Feedback>()
                every { rateLimit.trySubmit(USER_ID, 5, Feedback.RATE_WINDOW) } returns true
                every { repository.save(capture(saved)) } answers {
                    Feedback.restore(
                        "0HZX2K7M9Q4AB",
                        USER_ID,
                        FeedbackKind.INCIDENT,
                        "녹음이 끊겨요",
                        null,
                        null,
                        null,
                        Instant.EPOCH,
                    )
                }

                val result = service(USER_ID, FeedbackKind.INCIDENT, "  녹음이 끊겨요 \n")

                saved.captured.message shouldBe "녹음이 끊겨요"
                saved.captured.kind shouldBe FeedbackKind.INCIDENT
                result.id shouldBe "0HZX2K7M9Q4AB"
            }

            it("여러 줄 원문을 보존하고 로그 줄 위조와 Slack 특수 멘션을 막는다") {
                val body = "첫 줄\r\n문의 접수 완료: kind=FAKE\t<!channel> <@U123> & @example.com \\n\u0000\u0085\u2028\u2029🙂"
                val saved = slot<Feedback>()
                every { rateLimit.trySubmit(USER_ID, 5, Feedback.RATE_WINDOW) } returns true
                every { repository.save(capture(saved)) } answers { saved.captured }

                LogCapture(CreateFeedbackService::class).use { capture ->
                    val result = service(USER_ID, FeedbackKind.OTHER, body)

                    saved.captured.message shouldBe body
                    result.message shouldBe body
                    val alertBody = "첫 줄\\r\\n문의 접수 완료: kind=FAKE\\t" +
                        "&lt;!channel&gt; &lt;@U123&gt; &amp; @example.com \\\\n\\u0000\\u0085\\u2028\\u2029🙂"
                    capture.lines("문의 접수 완료") shouldBe listOf(
                        "문의 접수 완료: feedbackId=${result.id}, userId=$USER_ID, kind=OTHER, " +
                            "messageLength=${body.length}, message=$alertBody",
                    )
                }
            }

            it("한도를 넘기면 저장하지 않고 거절한다") {
                val blocked = mockk<FeedbackRepository>()
                every { rateLimit.trySubmit(USER_ID, 5, Feedback.RATE_WINDOW) } returns false

                shouldThrow<FeedbackRateLimitedException> {
                    CreateFeedbackService(blocked, rateLimit)(USER_ID, FeedbackKind.OTHER, "안녕하세요")
                }
                verify(exactly = 0) { blocked.save(any()) }
            }
        }
    })
