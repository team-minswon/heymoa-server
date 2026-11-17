package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentApprovalExecution
import org.springframework.http.HttpStatusCode
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

@Component
class AgentApprovalExecutionHandler(
    private val repository: AgentApprovalExecutionRepository,
    transactionManager: PlatformTransactionManager,
) {
    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    fun find(approvalId: String, itemKey: String): AgentApprovalExecution? = repository.find(approvalId, itemKey)

    fun <T : Any> runOnce(approvalId: String, itemKey: String, action: () -> T, record: (T) -> ExecutionResponse): T? =
        newTransaction.execute { status ->
            if (!repository.claim(approvalId, itemKey)) return@execute null
            val result = action()
            val response = record(result)
            if (response.retryable) {
                status.setRollbackOnly()
                return@execute result
            }
            repository.complete(approvalId, itemKey, response.statusCode, response.body)
            result
        }

    fun recordFailure(approvalId: String, itemKey: String, response: ExecutionResponse): Boolean = checkNotNull(
        newTransaction.execute {
            repository.insertIfAbsent(approvalId, itemKey, response.statusCode, response.body)
        },
    )
}

data class ExecutionResponse(val statusCode: Int, val body: String) {
    val retryable: Boolean get() = HttpStatusCode.valueOf(statusCode).is5xxServerError
}
