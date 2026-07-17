package com.heymoa.workspace.application

import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify

class CreateWorkspaceServiceTest :
    DescribeSpec({
        describe("워크스페이스를 추가 생성하면") {
            val command =
                CreateWorkspaceCommand(
                    userId = "0HZX2K7M9Q4AC",
                    name = " 제품팀 ",
                    description = " 회의 기록 ",
                )

            it("기존 기본값을 유지하고 생성자의 OWNER 멤버십을 저장한다") {
                val userRepository = mockk<UserRepository>()
                val workspaceRepository = mockk<WorkspaceRepository>()
                val workspaceMemberRepository = mockk<WorkspaceMemberRepository>()
                val service = CreateWorkspaceService(userRepository, workspaceRepository, workspaceMemberRepository)
                val user = User("홍길동", "existing-default@example.com", null, "0HZX2K7M9Q4AA")
                val workspaceSlot = slot<Workspace>()
                val memberSlot = slot<WorkspaceMember>()
                val savedWorkspace =
                    mockk<Workspace> {
                        every { id } returns "0HZX2K7M9Q4AB"
                        every { name } returns "제품팀"
                        every { description } returns "회의 기록"
                    }
                every { userRepository.findById(command.userId) } returns user
                every { workspaceRepository.save(capture(workspaceSlot)) } returns savedWorkspace
                every { workspaceMemberRepository.save(capture(memberSlot)) } answers { firstArg() }

                val result = service(command)

                workspaceSlot.captured.name shouldBe "제품팀"
                workspaceSlot.captured.description shouldBe "회의 기록"
                memberSlot.captured.workspaceId shouldBe "0HZX2K7M9Q4AB"
                memberSlot.captured.userId shouldBe command.userId
                memberSlot.captured.role shouldBe WorkspaceMemberRole.OWNER
                result.workspaceId shouldBe "0HZX2K7M9Q4AB"
                result.name shouldBe "제품팀"
                result.description shouldBe "회의 기록"
                result.role shouldBe WorkspaceMemberRole.OWNER
                result.isDefault shouldBe false
                user.defaultWorkspaceId shouldBe "0HZX2K7M9Q4AA"
                verify(exactly = 0) { userRepository.save(any()) }
            }

            it("기본 워크스페이스가 없으면 새 워크스페이스를 기본값으로 지정한다") {
                val userRepository = mockk<UserRepository>()
                val workspaceRepository = mockk<WorkspaceRepository>()
                val workspaceMemberRepository = mockk<WorkspaceMemberRepository>()
                val service = CreateWorkspaceService(userRepository, workspaceRepository, workspaceMemberRepository)
                val user = User("홍길동", "no-default@example.com", null, null)
                val savedWorkspace =
                    mockk<Workspace> {
                        every { id } returns "0HZX2K7M9Q4AB"
                        every { name } returns "제품팀"
                        every { description } returns "회의 기록"
                    }
                every { userRepository.findById(command.userId) } returns user
                every { workspaceRepository.save(any()) } returns savedWorkspace
                every { workspaceMemberRepository.save(any()) } answers { firstArg() }
                every { userRepository.save(user) } returns user

                val result = service(command)

                user.defaultWorkspaceId shouldBe "0HZX2K7M9Q4AB"
                result.role shouldBe WorkspaceMemberRole.OWNER
                result.isDefault shouldBe true
                verify(exactly = 1) { userRepository.save(user) }
            }
        }
    })
