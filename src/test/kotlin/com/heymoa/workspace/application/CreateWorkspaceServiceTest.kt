package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot

class CreateWorkspaceServiceTest :
    DescribeSpec({
        describe("워크스페이스를 추가 생성하면") {
            it("워크스페이스와 생성자의 ADMIN 멤버십을 저장한다") {
                val workspaceRepository = mockk<WorkspaceRepository>()
                val workspaceMemberRepository = mockk<WorkspaceMemberRepository>()
                val service = CreateWorkspaceService(workspaceRepository, workspaceMemberRepository)
                val command =
                    CreateWorkspaceCommand(
                        userId = "0HZX2K7M9Q4AC",
                        name = " 제품팀 ",
                        description = " 회의 기록 ",
                    )
                val workspaceSlot = slot<Workspace>()
                val memberSlot = slot<WorkspaceMember>()
                val savedWorkspace =
                    mockk<Workspace> {
                        every { id } returns "0HZX2K7M9Q4AB"
                        every { name } returns "제품팀"
                        every { description } returns "회의 기록"
                    }
                every { workspaceRepository.save(capture(workspaceSlot)) } returns savedWorkspace
                every { workspaceMemberRepository.save(capture(memberSlot)) } answers { firstArg() }

                val result = service(command)

                workspaceSlot.captured.name shouldBe "제품팀"
                workspaceSlot.captured.description shouldBe "회의 기록"
                memberSlot.captured.workspaceId shouldBe "0HZX2K7M9Q4AB"
                memberSlot.captured.userId shouldBe command.userId
                memberSlot.captured.role shouldBe WorkspaceMemberRole.ADMIN
                result.workspaceId shouldBe "0HZX2K7M9Q4AB"
                result.name shouldBe "제품팀"
                result.description shouldBe "회의 기록"
                result.role shouldBe WorkspaceMemberRole.ADMIN
                result.isDefault shouldBe false
            }
        }
    })
