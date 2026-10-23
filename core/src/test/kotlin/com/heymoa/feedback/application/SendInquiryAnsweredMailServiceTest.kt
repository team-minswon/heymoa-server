package com.heymoa.feedback.application

import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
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
        }
    })
