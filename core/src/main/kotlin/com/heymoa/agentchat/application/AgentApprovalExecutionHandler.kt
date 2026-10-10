package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentApprovalExecution
import org.springframework.http.HttpStatusCode
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

/**
 * 승인 하나로 한 쓰기를 한 번만 반영합니다. 키는 `(approvalId, itemKey)` — 단건 쓰기는
 * [AgentApprovalExecution.SINGLE_ITEM_KEY], 일괄 쓰기는 항목 인덱스입니다.
 */
@Component
class AgentApprovalExecutionHandler(
    private val repository: AgentApprovalExecutionRepository,
    transactionManager: PlatformTransactionManager,
) {
    /**
     * 늘 새 트랜잭션입니다. 항목별 일괄 쓰기는 컨트롤러 전체가 되돌릴 트랜잭션 안에서 돌므로(`AgentWriteRunner` 참고), 항목의
     * 반영과 기록은 그 밖에서 따로 커밋해야 합니다. 단건 쓰기는 바깥 트랜잭션이 없어 차이가 없습니다.
     */
    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    fun find(approvalId: String, itemKey: String): AgentApprovalExecution? = repository.find(approvalId, itemKey)

    /**
     * 키를 **먼저** 잡고 같은 트랜잭션에서 [action] 을 부른 뒤, [record] 가 만든 응답을 그 행에 채웁니다.
     * 동시에 온 같은 요청은 키에서 앞 트랜잭션을 기다리고, 앞이 커밋했으면 [action] 을 안 부른 채 null 을
     * 받습니다 — 호출자는 저장된 응답을 읽어 돌려줍니다.
     *
     * [action] 이 던지면 키까지 롤백됩니다. 업무 오류 응답은 [recordFailure] 로 따로 남깁니다.
     */
    fun <T : Any> runOnce(approvalId: String, itemKey: String, action: () -> T, record: (T) -> ExecutionResponse): T? =
        newTransaction.execute { status ->
            if (!repository.claim(approvalId, itemKey)) return@execute null
            val result = action()
            val response = record(result)
            // 키까지 롤백해 같은 승인의 재시도가 다시 돕니다
            if (response.retryable) {
                status.setRollbackOnly()
                return@execute result
            }
            repository.complete(approvalId, itemKey, response.statusCode, response.body)
            result
        }

    /** 롤백된 업무 오류의 응답을 별도 트랜잭션으로 남깁니다. 그 사이 다른 요청이 키를 채웠으면 false 입니다. */
    fun recordFailure(approvalId: String, itemKey: String, response: ExecutionResponse): Boolean = checkNotNull(
        newTransaction.execute {
            repository.insertIfAbsent(approvalId, itemKey, response.statusCode, response.body)
        },
    )
}

/** 실행 기록에 남기는 응답입니다. [body] 는 JSON 입니다. */
data class ExecutionResponse(val statusCode: Int, val body: String) {
    /**
     * 5xx 는 일시적일 수 있어 실행 기록에 남기지 않습니다 — 남기면 같은 승인의 재시도가 다시 돌지 않고 그 오류만 재생합니다.
     * 이 정책을 보는 곳은 이 값 하나입니다.
     */
    val retryable: Boolean get() = HttpStatusCode.valueOf(statusCode).is5xxServerError
}
