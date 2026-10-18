package com.heymoa.project.application

import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectTerm
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceTermRepository
import com.heymoa.workspace.domain.WorkspaceTerm
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.time.Instant

class GetProjectTermsServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val projects = mockk<ProjectRepository>()
        val terms = mockk<ProjectTermRepository>()
        val workspaceTerms = mockk<WorkspaceTermRepository>()
        val service = GetProjectTermsService(accessHandler, projects, terms, workspaceTerms)

        every { accessHandler.requireMember("W", "U") } returns mockk()

        describe("프로젝트 용어를 조회하면") {
            it("용어마다 워크스페이스 사전에도 있는지(대소문자 무시)를 싣고 100개 한도를 알린다") {
                every { projects.findByIdAndWorkspaceId("P", "W") } returns mockk<Project>()
                every { terms.findAllByProjectId("P") } returns listOf(
                    ProjectTerm.restore("T1", "P", "Kafka", Instant.EPOCH),
                    ProjectTerm.restore("T2", "P", "결제", Instant.EPOCH),
                )
                every { workspaceTerms.findAllByWorkspaceId("W") } returns
                    listOf(WorkspaceTerm.restore("WT", "W", "kafka", Instant.EPOCH))

                val result = service("U", "W", "P")

                result.limit shouldBe 100
                result.terms.map { it.term to it.inWorkspace } shouldBe listOf("Kafka" to true, "결제" to false)
            }

            it("프로젝트가 없으면 찾을 수 없음이다") {
                every { projects.findByIdAndWorkspaceId("P", "W") } returns null

                shouldThrow<ProjectNotFoundException> { service("U", "W", "P") }
            }
        }
    })
