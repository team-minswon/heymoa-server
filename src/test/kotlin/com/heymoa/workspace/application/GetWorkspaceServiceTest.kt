package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk

class GetWorkspaceServiceTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"

        describe("워크스페이스 상세 정보를 조회하면") {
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
