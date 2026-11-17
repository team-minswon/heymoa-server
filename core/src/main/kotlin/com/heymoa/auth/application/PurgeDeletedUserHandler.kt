package com.heymoa.auth.application

import com.heymoa.shared.application.AgentChatPurgePort
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@Component
class PurgeDeletedUserHandler(
    private val store: UserDataPurgePort,
    private val chats: AgentChatPurgePort,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    fun purge(userId: String) = newTransaction.executeWithoutResult {
        if (!store.lockUnpurged(userId)) return@executeWithoutResult
        val chatCount = chats.deleteAllOfUser(userId)
        store.purge(userId, clock.instant())
        log.info("탈퇴 개인 데이터 정리 완료: userId={}, chatCount={}", userId, chatCount)
    }
}
