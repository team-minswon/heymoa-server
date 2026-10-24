package com.heymoa.workspace.application

import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.domain.WorkspaceStatus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class SendWorkspaceAdminTransferredMailServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-10-24T00:00:00Z")

        fun workspace(status: WorkspaceStatus = WorkspaceStatus.ACTIVE) =
            Workspace.restore("W", "제품팀", null, true, now, now, status)

        fun member(role: WorkspaceMemberRole) = WorkspaceMember.restore("M", "W", "U", role, null, now, now)

        fun service(
            sender: EmailSendPort,
            workspace: Workspace? = workspace(),
            member: WorkspaceMember? = member(WorkspaceMemberRole.ADMIN),
        ) = SendWorkspaceAdminTransferredMailService(
            mockk<WorkspaceRepository> { every { findById("W") } returns workspace },
            mockk<WorkspaceMemberRepository> { every { findByWorkspaceIdAndUserId("W", "U") } returns member },
            mockk<UserRepository> {
                every { findById("U") } returns
                    User.restore("U", "앨리스", "a@example.com", null, now, now)
            },
            sender,
            MailMetrics(),
            WebProperties("https://heymoa.app"),
        )

        describe("관리자 승계 메일은") {
            it("지금도 관리자인 멤버에게 보낸다") {
                val sender = mockk<EmailSendPort>(relaxed = true)

                service(sender)("W", "U")

                verify(exactly = 1) { sender.send(any()) }
            }

            it("워크스페이스가 삭제 중이거나 수신자가 멤버가 아니거나 더는 관리자가 아니면 보내지 않는다") {
                val sender = mockk<EmailSendPort>(relaxed = true)

                service(sender, workspace = workspace(WorkspaceStatus.DELETING))("W", "U")
                service(sender, member = null)("W", "U")
                service(sender, member = member(WorkspaceMemberRole.MEMBER))("W", "U")

                verify(exactly = 0) { sender.send(any()) }
            }

            it("받는 주소 탓 거절은 삼키고 그 밖의 실패는 다시 던져 재배달한다") {
                val byRecipient = mockk<EmailSendPort> {
                    every { send(any()) } throws EmailRejectedException("MessageRejected", byRecipient = true)
                }
                val notByRecipient = mockk<EmailSendPort> {
                    every { send(any()) } throws EmailRejectedException("Throttling", byRecipient = false)
                }

                service(byRecipient)("W", "U")
                shouldThrow<EmailRejectedException> { service(notByRecipient)("W", "U") }
            }
        }
    })
