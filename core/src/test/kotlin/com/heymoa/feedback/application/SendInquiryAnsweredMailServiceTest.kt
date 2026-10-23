package com.heymoa.feedback.application

import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Instant

class SendInquiryAnsweredMailServiceTest :
    DescribeSpec({
        describe("문의 답변 메일은") {
            it("탈퇴한 사람에게 보내지 않는다(PRO-69)") {
                val now = Instant.parse("2026-10-23T00:00:00Z")
                val feedbacks = mockk<FeedbackRepository> {
                    every { findById("F") } returns
                        Feedback.restore("F", "U", FeedbackKind.QUESTION, "질문", "답", now, null, now)
                }
                val users = mockk<UserRepository> {
                    every { findById("U") } returns
                        User.restore("U", "앨리스", "deleted+U@deleted.invalid", null, now, now, deletedAt = now)
                }
                val sender = mockk<EmailSendPort>(relaxed = true)
                val service = SendInquiryAnsweredMailService(
                    feedbacks,
                    users,
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                    sender,
                    MailMetrics(),
                    WebProperties("https://heymoa.app"),
                )

                service("F", 1L)

                verify(exactly = 0) { sender.send(any()) }
            }

            it("발송 직전에 읽은 문의 원문과 답변을 싣는다(APP-1410)") {
                val now = Instant.parse("2026-10-23T00:00:00Z")
                val feedbacks = mockk<FeedbackRepository> {
                    every { findById("F") } returns
                        Feedback.restore("F", "U", FeedbackKind.QUESTION, "질문 원문", "답", now, null, now)
                }
                val users = mockk<UserRepository> {
                    every { findById("U") } returns User.restore("U", "앨리스", "a@example.com", null, now, now)
                }
                val sent = slot<InquiryAnsweredEmail>()
                val sender = mockk<EmailSendPort> { every { send(capture(sent)) } returns Unit }
                val service = SendInquiryAnsweredMailService(
                    feedbacks,
                    users,
                    mockk { every { receives(any(), any(), any()) } returns true },
                    mockk(relaxed = true),
                    sender,
                    MailMetrics(),
                    WebProperties("https://heymoa.app"),
                )

                service("F", 1L)

                sent.captured.question shouldBe "질문 원문"
                sent.captured.answer shouldBe "답"
            }
        }
    })
