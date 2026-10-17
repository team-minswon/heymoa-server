package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.project.application.AgentTaskQueryHandler
import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.shared.infra.AgentQueryProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class GetAgentTaskCandidatesServiceTest :
    DescribeSpec({
        val filter = mockk<AgentTaskQueryHandler>()
        val tasks = mockk<ProjectTaskQueryDao>()
        val service =
            GetAgentTaskCandidatesService(
                filter,
                tasks,
                AgentQueryProperties(defaultLimit = 2, maxLimit = 3, maxCandidates = 4),
            )
        val query = GetAgentTasksService.Query(null, null, null, null, false, false)

        beforeTest { clearMocks(filter, tasks) }

        describe("후보 묶음의 원본을 읽으면") {
            it("설정한 반환 기본값과 별도 후보 상한을 사용한다") {
                val scoped = WorkspaceTaskFilter(projectIds = setOf("project"))
                every { filter.filter("user", "workspace", query) } returns WorkspaceTaskFilter()
                every { tasks.taskCandidates("workspace", scoped, listOf("a", "b", "c", "d"), 3) } returns emptyList()
                val page = service("user", "workspace", query, setOf("project"), listOf("a", "b", "c", "d"), 0, null)
                page.batchExhausted shouldBe true
                page.examinedThroughCandidateIndex shouldBe 4
                page.nextCandidateIndex shouldBe null
                verify(exactly = 1) { tasks.taskCandidates("workspace", scoped, listOf("a", "b", "c", "d"), 3) }
            }

            it("잘못된 위치와 중복 후보와 각 상한 초과를 원본 조회 전에 거절한다") {
                shouldThrow<AgentQueryInvalidException> { service("u", "w", query, null, listOf("a"), 2, 1) }
                shouldThrow<AgentQueryInvalidException> { service("u", "w", query, null, listOf("a", "a"), 0, 1) }
                shouldThrow<AgentQueryInvalidException> {
                    service("u", "w", query, null, listOf("a", "b", "c", "d", "e"), 0, 1)
                }
                shouldThrow<AgentQueryInvalidException> { service("u", "w", query, null, listOf("a"), 0, 4) }
                verify(exactly = 0) { filter.filter(any(), any(), any()) }
            }
        }
    })
