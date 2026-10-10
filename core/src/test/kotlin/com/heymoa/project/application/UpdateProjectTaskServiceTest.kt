package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectTask
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.workspace.application.WorkspaceAccessHandler
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher

class UpdateProjectTaskServiceTest :
    DescribeSpec({
        val access = mockk<WorkspaceAccessHandler>()
        val projects = mockk<ProjectRepository>()
        val knowledge = mockk<ProjectKnowledgeRepository>()
        val assignees = mockk<AssigneeHandler>()
        val events = mockk<ApplicationEventPublisher>(relaxUnitFun = true)
        val service = UpdateProjectTaskService(PatchProjectTaskHandler(access, projects, knowledge, assignees, events))
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"
        val projectId = "0HZX2K7M9Q4AD"
        val taskId = "0HZX2K7M9Q4AE"

        fun command(content: String) = UpdateProjectTaskCommand(
            userId,
            workspaceId,
            projectId,
            taskId,
            1,
            content,
            KnowledgeTaskStatus.OPEN,
            null,
            null,
        )

        beforeTest {
            clearMocks(access, projects, knowledge, assignees, events)
            every { access.requireMember(workspaceId, userId) } returns mockk()
            every { projects.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId) } returns
                spyk(Project.create(workspaceId, "프로젝트")) { every { id } returns projectId }
            every { knowledge.findTask(projectId, taskId) } returns
                spyk(ProjectTask.create(projectId, "원래 내용")) { every { id } returns taskId }
            every { projects.save(any()) } answers { firstArg() }
            every { knowledge.saveTask(any()) } answers { firstArg() }
            every { knowledge.saveTaskRevision(any()) } returns mockk()
            every { assignees.resolve(emptyList()) } returns emptyMap()
        }

        describe("할 일을 수정하면") {
            it("값이 그대로면 개념 요약 계기를 내지 않는다") {
                service(command("원래 내용"))

                verify(exactly = 0) { events.publishEvent(any<ProjectKnowledgeChangedEvent>()) }
            }

            it("값이 바뀌면 개념 요약 계기를 낸다") {
                service(command("바뀐 내용"))

                verify { events.publishEvent(ProjectKnowledgeChangedEvent(projectId, userId)) }
            }
        }
    })
