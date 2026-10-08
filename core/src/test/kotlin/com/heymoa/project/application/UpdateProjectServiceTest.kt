package com.heymoa.project.application

import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.domain.Project
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher

class UpdateProjectServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val repository = mockk<ProjectRepository>()
        val events = mockk<ApplicationEventPublisher>(relaxUnitFun = true)
        val service = UpdateProjectService(accessHandler, repository, events)
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"
        val projectId = "0HZX2K7M9Q4AD"

        fun stored(description: String?) = spyk(Project.create(workspaceId, "프로젝트", description)) {
            every { id } returns projectId
        }

        beforeTest {
            clearMocks(accessHandler, repository, events)
            every { accessHandler.requireMember(workspaceId, userId) } returns mockk()
            every { repository.save(any()) } answers { firstArg() }
        }

        describe("프로젝트를 수정하면") {
            it("경로 워크스페이스에 프로젝트가 없으면 찾을 수 없음으로 처리한다") {
                every { repository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) } returns null

                shouldThrow<ProjectNotFoundException> {
                    service(UpdateProjectCommand(userId, workspaceId, projectId, "변경", null))
                }
            }

            it("설명이 그대로면 개념 요약 계기를 내지 않는다") {
                every { repository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) } returns stored("같은 설명")

                service(UpdateProjectCommand(userId, workspaceId, projectId, "다른 이름", "같은 설명"))

                verify(exactly = 0) { events.publishEvent(any<ProjectKnowledgeChangedEvent>()) }
            }

            it("설명이 바뀌면 개념 요약 계기를 낸다") {
                every { repository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) } returns stored("옛 설명")

                service(UpdateProjectCommand(userId, workspaceId, projectId, "프로젝트", "새 설명"))

                verify { events.publishEvent(ProjectKnowledgeChangedEvent(projectId, userId)) }
            }
        }
    })
