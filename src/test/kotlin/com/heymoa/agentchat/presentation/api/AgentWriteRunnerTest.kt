package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApprovalExecutionHandler
import com.heymoa.agentchat.application.AgentScope
import com.heymoa.agentchat.application.AgentScopeHandler
import com.heymoa.agentchat.domain.AgentScopeTarget
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.http.ResponseEntity
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/**
 * 일괄 쓰기는 승인한 턴의 카드를 요청마다 한 번만 푼다. 항목마다 풀면 50항목 요청이 메시지·노트 조회를 50번씩 한다.
 */
class AgentWriteRunnerTest :
    DescribeSpec({
        it("일괄 쓰기는 카드를 한 번 풀고 항목마다 그 값으로 판정한다") {
            val executions = mockk<AgentApprovalExecutionHandler> {
                every { find(any(), any()) } returns null
                every { runOnce<ResponseEntity<*>>(any(), any(), any(), any()) } answers {
                    thirdArg<() -> ResponseEntity<*>>().invoke()
                }
            }
            val cards = AgentScope(setOf("note-1"), emptySet(), setOf("project-1"))
            val scope = mockk<AgentScopeHandler>(relaxed = true) { every { cardsOf("turn-1") } returns cards }
            val runner =
                AgentWriteRunner(executions, scope, mockk(), mockk(), mockk<PlatformTransactionManager>(relaxed = true))
            val request = MockHttpServletRequest()
            RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))
            try {
                runner.perItem("approval-1", "turn-1", AgentScopeTarget.TASK, request) {
                    runner.each(listOf("a", "b", "c"), { "project-1" }) { ResponseEntity.ok("done") }
                    ResponseEntity.ok().build<Unit>()
                }
            } finally {
                RequestContextHolder.resetRequestAttributes()
            }

            verify(exactly = 1) { scope.cardsOf("turn-1") }
            verify(exactly = 3) { scope.require("turn-1", cards, AgentScopeTarget.TASK, "project-1", true) }
        }
    })
