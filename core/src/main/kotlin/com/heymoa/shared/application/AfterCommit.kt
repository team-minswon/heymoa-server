package com.heymoa.shared.application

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

/**
 * 트랜잭션이 끝난 뒤(커밋이든 롤백이든) [action] 을 부른다. 예외로 되돌려지는 거절을 세는 자리에 쓴다. 여기서 던진 예외는 Spring 이
 * 로그만 남기고 삼켜 트랜잭션 결과를 바꾸지 않는다. 트랜잭션 밖이면 바로 부른다.
 */
fun afterCompletion(action: () -> Unit) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
        action()
        return
    }
    TransactionSynchronizationManager.registerSynchronization(
        object : TransactionSynchronization {
            override fun afterCompletion(status: Int) = action()
        },
    )
}
