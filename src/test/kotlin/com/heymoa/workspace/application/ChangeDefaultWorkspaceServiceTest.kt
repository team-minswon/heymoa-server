package com.heymoa.workspace.application

import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class ChangeDefaultWorkspaceServiceTest :
    DescribeSpec({
        val userId = "01USER0000001"
        val currentWorkspaceId = "01WORKSPACE01"
        val targetWorkspaceId = "01WORKSPACE02"

        describe("기본 워크스페이스를 변경할 때") {
            it("참여 중인 다른 워크스페이스로 변경한다") {
                val userRepository = mockk<UserRepository>()
                val memberRepository = mockk<WorkspaceMemberRepository>()
                val service = ChangeDefaultWorkspaceService(userRepository, memberRepository)
                val user = User("홍길동", "hong@example.com", null, currentWorkspaceId)
                val member = WorkspaceMember(targetWorkspaceId, userId, WorkspaceMemberRole.MEMBER)
                every { memberRepository.findByWorkspaceIdAndUserId(targetWorkspaceId, userId) } returns member
                every { userRepository.findById(userId) } returns user
                every { userRepository.save(user) } returns user

                val result = service(userId, targetWorkspaceId)

                result.workspaceId shouldBe targetWorkspaceId
                user.defaultWorkspaceId shouldBe targetWorkspaceId
            }

            it("이미 기본값인 워크스페이스를 지정하면 저장하지 않는다") {
                val userRepository = mockk<UserRepository>()
                val memberRepository = mockk<WorkspaceMemberRepository>()
                val service = ChangeDefaultWorkspaceService(userRepository, memberRepository)
                val user = User("홍길동", "hong@example.com", null, currentWorkspaceId)
                val member = WorkspaceMember(currentWorkspaceId, userId, WorkspaceMemberRole.ADMIN)
                every { memberRepository.findByWorkspaceIdAndUserId(currentWorkspaceId, userId) } returns member
                every { userRepository.findById(userId) } returns user

                val result = service(userId, currentWorkspaceId)

                result.workspaceId shouldBe currentWorkspaceId
                verify(exactly = 0) { userRepository.save(any()) }
            }

            it("멤버십이 없으면 워크스페이스를 찾을 수 없는 것으로 처리한다") {
                val userRepository = mockk<UserRepository>()
                val memberRepository = mockk<WorkspaceMemberRepository>()
                val service = ChangeDefaultWorkspaceService(userRepository, memberRepository)
                every { memberRepository.findByWorkspaceIdAndUserId(targetWorkspaceId, userId) } returns null

                shouldThrow<WorkspaceNotFoundException> { service(userId, targetWorkspaceId) }
            }
        }
    })
