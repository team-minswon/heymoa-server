package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

private const val WORKSPACE_ID = "0HZX2K7M9Q4AW"
private const val USER_ID = "0HZX2K7M9Q4AU"

/** 락과 영속은 [WorkspaceMemberChangeIT]·[WorkspaceMemberConcurrencyIT]가 본다. 여기는 개수 판정만이다. */
class WorkspaceMemberChangeHandlerTest :
    DescribeSpec({
        val memberRepository = mockk<WorkspaceMemberRepository>()
        val handler = WorkspaceMemberChangeHandler(mockk(), memberRepository)

        beforeTest { clearMocks(memberRepository) }

        fun admins(count: Long) {
            every { memberRepository.countByWorkspaceIdAndRole(WORKSPACE_ID, WorkspaceMemberRole.ADMIN) } returns count
        }

        describe("ADMIN 자리에서 빠지려는 멤버가") {
            val admin = WorkspaceMember.create(WORKSPACE_ID, USER_ID, WorkspaceMemberRole.ADMIN)

            it("마지막 관리자면 거부한다") {
                admins(1)

                shouldThrow<LastWorkspaceAdminException> { handler.requireAdminRemains(admin) }
            }

            it("관리자가 둘이면 통과한다") {
                admins(2)

                handler.requireAdminRemains(admin)
            }
        }

        describe("ADMIN 이 아닌 멤버는") {
            it("관리자 수를 세지 않고 통과한다") {
                val member = WorkspaceMember.create(WORKSPACE_ID, USER_ID, WorkspaceMemberRole.MEMBER)

                handler.requireAdminRemains(member)

                verify(exactly = 0) { memberRepository.countByWorkspaceIdAndRole(any(), any()) }
                member.role shouldBe WorkspaceMemberRole.MEMBER
            }
        }
    })
