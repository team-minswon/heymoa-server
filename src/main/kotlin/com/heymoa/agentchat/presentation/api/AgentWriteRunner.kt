package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApprovalExecutionHandler
import com.heymoa.agentchat.application.AgentScope
import com.heymoa.agentchat.application.AgentScopeHandler
import com.heymoa.agentchat.application.ExecutionResponse
import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.presentation.api.dto.AgentBatchWriteResponse
import com.heymoa.common.domain.BaseException
import com.heymoa.common.presentation.api.GlobalExceptionHandler
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import tools.jackson.databind.json.JsonMapper

/**
 * 승인 하나로 한 쓰기를 한 번만 반영하는 자리(spec 가드 5·6). 단건 쓰기는 [AgentApiAspect] 가 요청 전체를 키 하나로,
 * 일괄 쓰기는 컨트롤러가 [each] 로 항목마다 항목 인덱스를 키로 돌린다. 둘이 같은 [once] 를 지난다.
 */
@Component
class AgentWriteRunner(
    private val executionHandler: AgentApprovalExecutionHandler,
    private val scopeHandler: AgentScopeHandler,
    private val exceptionHandler: GlobalExceptionHandler,
    private val mapper: JsonMapper,
    transactionManager: PlatformTransactionManager,
) {
    private val discarded = TransactionTemplate(transactionManager)

    /**
     * 항목별 일괄 쓰기의 컨트롤러 전체를 [handler] 로 돌린다. 컨트롤러는 늘 되돌리는 트랜잭션 안에서 돈다 — 항목은 [each] 가
     * 새 트랜잭션으로 반영·기록하므로 남고, [each] 를 거치지 않은 쓰기는 같이 되돌려져 실행 기록 없이 남지 않는다.
     * 컨트롤러가 [each] 를 부르지 않았으면 프로그래밍 오류로 끊는다. 항목의 카드 범위는 승인한 턴 [turnId] 의 카드를 여기서 한 번 풀어 [scope] 로 본다.
     */
    fun perItem(
        approvalId: String,
        turnId: String,
        scope: AgentScopeTarget,
        request: HttpServletRequest,
        handler: () -> ResponseEntity<*>,
    ): ResponseEntity<*> {
        request.setAttribute(PER_ITEM, PerItem(approvalId, turnId, scope, scopeHandler.cardsOf(turnId)))
        val response = discarded.execute { status ->
            status.setRollbackOnly()
            handler()
        }
        check(request.getAttribute(PER_ITEM_RAN) == true) { "항목별 쓰기가 항목을 실행 기록 없이 처리했습니다." }
        return checkNotNull(response)
    }

    /**
     * [items] 를 차례로 [action] 에 넘긴다. 항목마다 따로 트랜잭션이라 한 항목이 권한·상태로 거절돼도 나머지는 반영되고,
     * 응답은 요청 순서대로 항목마다 단건 쓰기와 같은 상태·본문이다. 같은 승인으로 다시 오면 끝난 항목은 부르지 않고 저장한
     * 결과를 돌려준다.
     *
     * 항목마다 [scopeTargetOf] 의 값이 승인한 턴의 카드 범위 안인지 먼저 본다. 범위 밖 항목만 `AGENT_SCOPE_DENIED` 로 실패하고
     * 그 결과도 실행 기록에 남는다 — 같은 턴의 범위는 바뀌지 않으므로 다시 와도 같은 답이다.
     *
     * `@ApprovedAgentWrite(perItem = true)` 메서드 안에서만 부른다([perItem]) — 승인은 가드가 이미 봤고, 키의 승인 ID 도
     * 가드가 검증한 값을 쓴다.
     */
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
        val results = items.mapIndexed { index, item ->
            once(perItem.approvalId, index.toString(), request) {
                scopeHandler.require(perItem.turnId, perItem.cards, perItem.scope, scopeTargetOf(item), write = true)
                action(item)
            }
        }
        return AgentBatchWriteResponse(results.map(AgentBatchWriteResponse.Item::of))
    }

    /**
     * 실행 기록이 있으면 재생하고, 없으면 키를 잡고 같은 트랜잭션에서 [action] 을 부른 뒤 응답을 저장한다. 업무 오류는
     * [action] 의 트랜잭션이 롤백되므로 그 응답을 따로 남긴다. 예상 못 한 예외와 5xx 응답은 남기지 않는다 — 다시 시도하면 다시 돈다.
     */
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
            // 5xx 는 일시적일 수 있다 -- 남기면 같은 승인의 재시도가 다시 돌지 않고 그 오류만 재생한다
            if (response.statusCode.is5xxServerError) return response
            if (executionHandler.recordFailure(approvalId, key, toRecord(response))) {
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

    private fun replay(execution: AgentApprovalExecution): ResponseEntity<*> = ResponseEntity
        .status(checkNotNull(execution.statusCode) { "응답이 비어 있는 실행 기록입니다." })
        .contentType(MediaType.APPLICATION_JSON)
        .body(mapper.readTree(checkNotNull(execution.response) { "응답이 비어 있는 실행 기록입니다." }))

    private fun currentRequest(): HttpServletRequest =
        (RequestContextHolder.currentRequestAttributes() as ServletRequestAttributes).request

    private data class PerItem(
        val approvalId: String,
        val turnId: String,
        val scope: AgentScopeTarget,
        val cards: AgentScope?,
    )

    companion object {
        private const val PER_ITEM = "com.heymoa.agentchat.perItem"
        private const val PER_ITEM_RAN = "com.heymoa.agentchat.perItemRan"
    }
}
