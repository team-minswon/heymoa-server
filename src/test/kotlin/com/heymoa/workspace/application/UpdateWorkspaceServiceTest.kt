package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.UpdateWorkspaceCommand
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify

class UpdateWorkspaceServiceTest :
    DescribeSpec({
        val userId = "01USER0000001"
        val workspaceId = "01WORKSPACE01"
        val command = UpdateWorkspaceCommand(userId, workspaceId, " 제품팀 ", " 설명 ")

        describe("워크스페이스 정보를 변경할 때") {
            it("ADMIN이면 정보를 변경한다") {
                val workspaceRepository = mockk<WorkspaceRepository>()
                val memberRepository = mockk<WorkspaceMemberRepository>()
                val service = UpdateWorkspaceService(workspaceRepository, WorkspaceAccessHandler(memberRepository))
                val member = WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.ADMIN)
                val workspace = mockk<Workspace>()
                val savedWorkspace = mockk<Workspace> {
                    every { id } returns workspaceId
                    every { name } returns "제품팀"
                    every { description } returns "설명"
                }
                every { memberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns member
                every { workspaceRepository.findById(workspaceId) } returns workspace
                every { workspace.update(command.name, command.description) } just Runs
                every { workspaceRepository.save(workspace) } returns savedWorkspace

                val result = service(command)

                result.name shouldBe "제품팀"
                result.description shouldBe "설명"
                verify(exactly = 1) { workspace.update(command.name, command.description) }
            }

            it("MEMBER이면 권한 없음으로 처리한다") {
                val workspaceRepository = mockk<WorkspaceRepository>()
                val memberRepository = mockk<WorkspaceMemberRepository>()
                val service = UpdateWorkspaceService(workspaceRepository, WorkspaceAccessHandler(memberRepository))
                val member = WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.MEMBER)
                every { memberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns member

                shouldThrow<WorkspaceAccessDeniedException> { service(command) }
            }

            it("멤버십이 없으면 워크스페이스를 찾을 수 없는 것으로 처리한다") {
                val workspaceRepository = mockk<WorkspaceRepository>()
                val memberRepository = mockk<WorkspaceMemberRepository>()
                val service = UpdateWorkspaceService(workspaceRepository, WorkspaceAccessHandler(memberRepository))
                every { memberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns null

                shouldThrow<WorkspaceNotFoundException> { service(command) }
            }
        }
    })
