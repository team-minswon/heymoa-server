package com.heymoa.workspace.application

import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class SendWorkspaceDeletedMailServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-10-24T00:00:00Z")

        fun service(user: User, sender: EmailSendPort) = SendWorkspaceDeletedMailService(
            mockk<UserRepository> { every { findById("U") } returns user },
            sender,
            MailMetrics(),
            WebProperties("https://heymoa.app"),
        )

        val alive = User.restore("U", "앨리스", "a@example.com", null, now, now)

        describe("워크스페이스 삭제 메일은") {
            it("탈퇴한 사람에게 보내지 않는다") {
                val sender = mockk<EmailSendPort>(relaxed = true)
                val deleted = User.restore("U", "앨리스", "deleted+U@deleted.invalid", null, now, now, deletedAt = now)

                service(deleted, sender)("W", "U", "제품팀", now)

                verify(exactly = 0) { sender.send(any()) }
            }

            it("받는 주소 탓 거절은 삼키고 그 밖의 실패는 다시 던져 재배달한다") {
                val byRecipient = mockk<EmailSendPort> {
                    every { send(any()) } throws EmailRejectedException("MessageRejected", byRecipient = true)
                }
                val notByRecipient = mockk<EmailSendPort> {
                    every { send(any()) } throws EmailRejectedException("Throttling", byRecipient = false)
                }

                service(alive, byRecipient)("W", "U", "제품팀", now)
                shouldThrow<EmailRejectedException> { service(alive, notByRecipient)("W", "U", "제품팀", now) }
            }
        }
    })
