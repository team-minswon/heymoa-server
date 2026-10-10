package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApprovalExecutionHandler
import com.heymoa.agentchat.application.AgentScope
import com.heymoa.agentchat.application.AgentScopeHandler
import com.heymoa.agentchat.application.AgentWriteGrant
import com.heymoa.agentchat.application.ResolvedAgentScope
import com.heymoa.agentchat.domain.AgentScopeTarget
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.http.ResponseEntity
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/**
 * 일괄 쓰기는 승인한 턴의 카드와 항목 대상의 워크스페이스를 요청마다 한 번만 풉니다. 항목마다 풀면 50항목 요청이 메시지·노트·
 * 프로젝트 조회를 50번씩 합니다.
 */
class AgentWriteRunnerTest {
    @Test
    fun `일괄 쓰기는 판정 값을 한 번 풀고 항목마다 그 값으로 판정한다`() {
        val executions = mockk<AgentApprovalExecutionHandler> {
            every { find(any(), any()) } returns null
            every { runOnce<ResponseEntity<*>>(any(), any(), any(), any()) } answers {
                thirdArg<() -> ResponseEntity<*>>().invoke()
            }
        }
        val resolved = ResolvedAgentScope(
            "workspace-1",
            AgentScope(setOf("note-1"), emptySet(), setOf("project-1")),
            setOf("project-1"),
        )
        val scope = mockk<AgentScopeHandler>(relaxed = true) {
            every { resolve("turn-1", "workspace-1", AgentScopeTarget.TASK, setOf("project-1")) } returns resolved
        }
        val runner =
            AgentWriteRunner(executions, scope, mockk(), mockk(), mockk<PlatformTransactionManager>(relaxed = true))
        val request = MockHttpServletRequest()
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))
        try {
            runner.perItem(AgentWriteGrant("approval-1", "turn-1", "workspace-1"), AgentScopeTarget.TASK, request) {
                runner.each(listOf("a", "b", "c"), { "project-1" }) { ResponseEntity.ok("done") }
                ResponseEntity.ok().build<Unit>()
            }
        } finally {
            RequestContextHolder.resetRequestAttributes()
        }

        verify(exactly = 1) { scope.resolve(any(), any(), any(), any()) }
        verify(exactly = 3) {
            scope.require("turn-1", resolved, AgentScopeTarget.TASK, "project-1", true)
        }
    }
}
