package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class WorkspaceAccessHandlerTest :
    DescribeSpec({
        val repository = mockk<WorkspaceMemberRepository>()
        val handler = WorkspaceAccessHandler(repository)
        val workspaceId = "0HZX2K7M9Q4AB"
        val userId = "0HZX2K7M9Q4AC"

        describe("워크스페이스 멤버 접근을 확인하면") {
            it("멤버를 반환한다") {
                val member = WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.MEMBER)
                every { repository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns member

                handler.requireMember(workspaceId, userId) shouldBe member
            }

            it("비멤버는 찾을 수 없음으로 처리한다") {
                every { repository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns null

                shouldThrow<WorkspaceNotFoundException> {
                    handler.requireMember(workspaceId, userId)
                }
            }
        }

        describe("워크스페이스 관리 권한을 확인하면") {
            it("OWNER를 반환한다") {
                val owner = WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.OWNER)
                every { repository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns owner

                handler.requireManager(workspaceId, userId) shouldBe owner
            }

            it("ADMIN을 반환한다") {
                val admin = WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.ADMIN)
                every { repository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns admin

                handler.requireManager(workspaceId, userId) shouldBe admin
            }

            it("MEMBER는 권한 없음으로 처리한다") {
                every { repository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns
                    WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.MEMBER)

                shouldThrow<WorkspaceAccessDeniedException> {
                    handler.requireManager(workspaceId, userId)
                }
            }
        }
    })
