package com.heymoa.workspace.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

private const val WORKSPACE_ID = "0HZX2K7M9Q4AB"
private const val USER_ID = "0HZUSER0001AB"

class WorkspaceMemberTest :
    DescribeSpec({
        describe("워크스페이스 멤버는") {
            it("역할을 바꾼다") {
                val member = WorkspaceMember(WORKSPACE_ID, USER_ID, WorkspaceMemberRole.MEMBER)

                member.changeRole(WorkspaceMemberRole.ADMIN)

                member.role shouldBe WorkspaceMemberRole.ADMIN
            }

            it("같은 역할로 바꿔도 그대로 둔다") {
                val member = WorkspaceMember(WORKSPACE_ID, USER_ID, WorkspaceMemberRole.ADMIN)

                member.changeRole(WorkspaceMemberRole.ADMIN)

                member.role shouldBe WorkspaceMemberRole.ADMIN
            }
        }
    })
