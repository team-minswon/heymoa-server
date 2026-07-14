package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class GetWorkspaceServiceTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"

        describe("워크스페이스 상세 정보를 조회하면") {
            it("멤버에게 조회 결과를 반환한다") {
                val workspaceQueryDao = mockk<WorkspaceQueryDao>()
                val service = GetWorkspaceService(workspaceQueryDao)
                val projection = WorkspaceSummaryProjection(
                    workspaceId = workspaceId,
                    name = "제품팀",
                    description = "회의 기록",
                    role = WorkspaceMemberRole.MEMBER,
                    isDefault = false,
                )
                every {
                    workspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId, userId)
                } returns projection

                service(userId, workspaceId) shouldBe projection

                verify(exactly = 1) {
                    workspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId, userId)
                }
            }

            it("조회 결과가 없으면 워크스페이스를 찾을 수 없는 것으로 처리한다") {
                val workspaceQueryDao = mockk<WorkspaceQueryDao>()
                val service = GetWorkspaceService(workspaceQueryDao)
                every {
                    workspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId, userId)
                } returns null

                shouldThrow<WorkspaceNotFoundException> {
                    service(userId, workspaceId)
                }
            }
        }
    })
