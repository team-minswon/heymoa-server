package com.heymoa.support.concurrent

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

fun commitBehind(
    transactionManager: PlatformTransactionManager,
    held: () -> Unit,
    blocked: () -> Unit,
    beforeCommit: () -> Unit = {},
) {
    val jdbc = JdbcTemplate(requireNotNull((transactionManager as JpaTransactionManager).dataSource))
    val pool = Executors.newSingleThreadExecutor()
    try {
        val future = TransactionTemplate(transactionManager).execute {
            held()
            val future = pool.submit(blocked)
            awaitLockWaiters(jdbc, backendPid(jdbc))
            check(!future.isDone) { "줄 선 작업이 잠금을 쥔 트랜잭션 커밋 전에 끝났습니다." }
            beforeCommit()
            future
        }
        requireNotNull(future).get(10, TimeUnit.SECONDS)
    } finally {
        pool.shutdownNow()
    }
}
