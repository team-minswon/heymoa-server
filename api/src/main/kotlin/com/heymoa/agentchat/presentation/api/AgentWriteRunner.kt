package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApprovalExecutionHandler
import com.heymoa.agentchat.application.AgentScopeHandler
import com.heymoa.agentchat.application.AgentWriteGrant
import com.heymoa.agentchat.application.ExecutionResponse
import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.presentation.api.dto.AgentBatchWriteResponse
import com.heymoa.common.presentation.api.GlobalExceptionHandler
import com.heymoa.shared.domain.BaseException
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

@Component
class AgentWriteRunner(
    private val executionHandler: AgentApprovalExecutionHandler,
    private val scopeHandler: AgentScopeHandler,
    private val exceptionHandler: GlobalExceptionHandler,
    private val mapper: JsonMapper,
    transactionManager: PlatformTransactionManager,
) {
    private val discarded = TransactionTemplate(transactionManager)

    fun perItem(
        grant: AgentWriteGrant,
        scope: AgentScopeTarget,
        request: HttpServletRequest,
        handler: () -> ResponseEntity<*>,
    ): ResponseEntity<*> {
        request.setAttribute(PER_ITEM, PerItem(grant, scope))
        val response = discarded.execute { status ->
            status.setRollbackOnly()
            handler()
        }
        check(request.getAttribute(PER_ITEM_RAN) == true) { "항목별 쓰기가 항목을 실행 기록 없이 처리했습니다." }
        return checkNotNull(response)
    }

    fun <I> each(
        items: List<I>,
        scopeTargetOf: (I) -> String,
        action: (I) -> ResponseEntity<*>,
    ): AgentBatchWriteResponse {
        val request = currentRequest()
        val perItem = checkNotNull(request.getAttribute(PER_ITEM) as PerItem?) {
            "항목별 쓰기는 perItem 가드 안에서만 돕니다."
        }
        request.setAttribute(PER_ITEM_RAN, true)
        val grant = perItem.grant
        val targets = items.map(scopeTargetOf).toSet()
        val resolved = scopeHandler.resolve(grant.turnId, grant.workspaceId, perItem.scope, targets)
        val results = items.mapIndexed { index, item ->
            once(grant.approvalId, index.toString(), request) {
                scopeHandler.require(grant.turnId, resolved, perItem.scope, scopeTargetOf(item), write = true)
                action(item)
            }
        }
        return AgentBatchWriteResponse(results.map(AgentBatchWriteResponse.Item::of))
    }

    fun once(
        approvalId: String,
        key: String,
        request: HttpServletRequest,
        action: () -> ResponseEntity<*>,
    ): ResponseEntity<*> {
        executionHandler.find(approvalId, key)?.let { return replay(it) }
        return try {
            executionHandler.runOnce(approvalId, key, action, ::toRecord) ?: replayStored(approvalId, key)
        } catch (e: BaseException) {
            val response = exceptionHandler.handleBaseException(e, request)
            val record = toRecord(response)
            if (record.retryable) return response
            if (executionHandler.recordFailure(approvalId, key, record)) {
                response
            } else {
                replayStored(approvalId, key)
            }
        }
    }

    private fun toRecord(response: ResponseEntity<*>) =
        ExecutionResponse(response.statusCode.value(), mapper.writeValueAsString(response.body))

    private fun replayStored(approvalId: String, key: String): ResponseEntity<*> =
        replay(checkNotNull(executionHandler.find(approvalId, key)) { "잡힌 실행 기록 키가 사라졌습니다." })

    private fun replay(execution: AgentApprovalExecution): ResponseEntity<*> {
        val statusCode = execution.statusCode
        val body = execution.response
        check(statusCode != null && body != null) { "응답이 비어 있는 실행 기록입니다." }
        return ResponseEntity.status(statusCode).contentType(MediaType.APPLICATION_JSON).body(mapper.readTree(body))
    }

    private data class PerItem(val grant: AgentWriteGrant, val scope: AgentScopeTarget)

    companion object {
        private const val PER_ITEM = "com.heymoa.agentchat.perItem"
        private const val PER_ITEM_RAN = "com.heymoa.agentchat.perItemRan"
    }
}
