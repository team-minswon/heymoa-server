package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectCommand
import com.heymoa.project.domain.Project
import com.heymoa.workspace.application.WorkspaceAccessHandler
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.time.Instant

class CreateProjectServiceTest :
    DescribeSpec({
        describe("프로젝트를 생성하면") {
            it("멤버 접근을 확인하고 정규화한 프로젝트를 저장한다") {
                val accessHandler = mockk<WorkspaceAccessHandler>()
                val repository = mockk<ProjectRepository>()
                val service = CreateProjectService(accessHandler, repository)
                val command = CreateProjectCommand("0HZX2K7M9Q4AC", "0HZX2K7M9Q4AB", " 제품 ", " 설명 ")
                val projectSlot = slot<Project>()
                val now = Instant.parse("2026-07-13T00:00:00Z")
                val savedProject = mockk<Project> {
                    every { id } returns "0HZX2K7M9Q4AD"
                    every { workspaceId } returns command.workspaceId
                    every { name } returns "제품"
                    every { description } returns "설명"
                    every { createdAt } returns now
                    every { updatedAt } returns now
                }
                every { accessHandler.requireMember(command.workspaceId, command.userId) } returns mockk()
                every { repository.save(capture(projectSlot)) } returns savedProject

                val result = service(command)

                result.name shouldBe "제품"
                result.description shouldBe "설명"
                projectSlot.captured.workspaceId shouldBe command.workspaceId
                projectSlot.captured.name shouldBe "제품"
                projectSlot.captured.description shouldBe "설명"
            }
        }
    })
