package com.heymoa.common.infra.persistence

import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * 트랜잭션이 커밋된 뒤에 [action] 을 부른다. 롤백되면 안 부른다.
 *
 * 트랜잭션 밖이면 바로 부른다. 되돌릴 것이 없기 때문이다.
 */
fun afterCommit(action: () -> Unit) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
        action()
        return
    }
    TransactionSynchronizationManager.registerSynchronization(
        object : TransactionSynchronization {
            override fun afterCommit() = action()
        },
    )
}
