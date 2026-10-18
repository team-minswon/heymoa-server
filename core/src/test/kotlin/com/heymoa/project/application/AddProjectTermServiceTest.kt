package com.heymoa.project.application

import com.heymoa.project.application.dto.AddProjectTermCommand
import com.heymoa.project.application.exception.TermInWorkspaceException
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectTerm
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.application.exception.TermLimitExceededException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceTermRepository
import com.heymoa.workspace.domain.WorkspaceTerm
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class AddProjectTermServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val projects = mockk<ProjectRepository>()
        val terms = mockk<ProjectTermRepository>()
        val workspaceTerms = mockk<WorkspaceTermRepository>()
        val service = AddProjectTermService(accessHandler, projects, terms, workspaceTerms)
        val command = AddProjectTermCommand("U", "W", "P", " Kafka ")

        fun stored(id: String, term: String) = ProjectTerm.restore(id, "P", term, Instant.EPOCH)

        beforeTest {
            clearMocks(accessHandler, projects, terms, workspaceTerms)
            every { accessHandler.requireMember("W", "U") } returns mockk()
            every { projects.findByIdAndWorkspaceIdForUpdate("P", "W") } returns mockk<Project>()
            every { workspaceTerms.findByWorkspaceIdAndKey("W", "kafka") } returns null
            every { terms.findByProjectIdAndKey("P", "kafka") } returns null
            every { terms.countByProjectId("P") } returns 0
        }

        describe("용어를 더하면") {
            it("새 용어를 저장하고 워크스페이스에는 없다고 알린다") {
                every { terms.save(any()) } answers { stored("T1", firstArg<ProjectTerm>().term) }

                val added = service(command)

                added.created shouldBe true
                added.term.term shouldBe "Kafka"
                added.term.inWorkspace shouldBe false
            }

            it("프로젝트에 같은 용어가 있으면 그 항목을 돌려준다 — 워크스페이스에도 있으면 inWorkspace 로 알린다") {
                every { terms.findByProjectIdAndKey("P", "kafka") } returns stored("T0", "Kafka")
                every { workspaceTerms.findByWorkspaceIdAndKey("W", "kafka") } returns
                    WorkspaceTerm.restore("WT", "W", "kafka", Instant.EPOCH)

                val added = service(command)

                added.created shouldBe false
                added.term.termId shouldBe "T0"
                added.term.inWorkspace shouldBe true
                verify(exactly = 0) { terms.save(any()) }
            }

            it("새 용어가 워크스페이스 사전에 이미 있으면 저장하지 않고 거절한다") {
                every { workspaceTerms.findByWorkspaceIdAndKey("W", "kafka") } returns
                    WorkspaceTerm.restore("WT", "W", "KAFKA", Instant.EPOCH)

                shouldThrow<TermInWorkspaceException> { service(command) }
                verify(exactly = 0) { terms.save(any()) }
            }

            it("100개를 채웠으면 거절한다") {
                every { terms.countByProjectId("P") } returns 100

                shouldThrow<TermLimitExceededException> { service(command) }
                verify(exactly = 0) { terms.save(any()) }
            }

            it("경로 워크스페이스에 프로젝트가 없으면 찾을 수 없음이다") {
                every { projects.findByIdAndWorkspaceIdForUpdate("P", "W") } returns null

                shouldThrow<ProjectNotFoundException> { service(command) }
            }
        }
    })
