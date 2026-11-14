package com.heymoa.support.concurrent

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * [held] 가 잠근 행 뒤에 [blocked] 를 줄 세우고, [held] 쪽이 커밋된 **뒤에야** [blocked] 가 끝나게 합니다.
 *
 * 「잠그기 전에 읽은 스냅샷으로 잠근 뒤를 판정한다」 류의 결함은 두 트랜잭션이 이 순서로 겹쳐야만 보입니다. 줄을 섰는지는
 * [awaitLockWaiters] 로 [held] 의 커넥션에 막힌 PostgreSQL backend 가 생겼는지로 봅니다 — 「아직 안 끝났다」는 스레드가 늦게 떠도
 * 같아서 증거가 아닙니다(codex 리뷰 3회차 10번). 10초 안에 줄을 서지 않으면 검사 자체가 틀린 것이라 실패합니다.
 *
 * [beforeCommit] 은 [blocked] 가 줄 선 것을 확인한 뒤, 같은 트랜잭션에서 커밋 직전에 돕니다.
 */
fun commitBehind(
    transactionManager: PlatformTransactionManager,
    held: () -> Unit,
    blocked: () -> Unit,
    beforeCommit: () -> Unit = {},
) {
    // 트랜잭션 안에서 같은 DataSource 의 JdbcTemplate 은 그 트랜잭션의 커넥션을 쓴다(holder PID 를 읽는 자리)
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
