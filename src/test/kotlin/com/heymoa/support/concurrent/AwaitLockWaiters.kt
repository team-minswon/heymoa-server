package com.heymoa.support.concurrent

import org.springframework.jdbc.core.JdbcTemplate
import java.util.concurrent.TimeUnit

fun backendPid(jdbc: JdbcTemplate): Int =
    requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java))

/**
 * [holderPid] 커넥션이 쥔 잠금 뒤에 다른 커넥션 [count] 개가 줄을 설 때까지 기다립니다. 행 잠금 대기열은 앞의 대기자에게 막힌 것으로
 * 보여 그 뒤에 줄 선 커넥션까지 셉니다. `pg_stat_activity` 는 트랜잭션 안에서 처음 읽은 값을 끝까지 돌려주므로 매번 통계 스냅샷을 비웁니다.
 */
fun awaitLockWaiters(jdbc: JdbcTemplate, holderPid: Int, count: Int = 1) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (System.nanoTime() < deadline) {
        jdbc.execute("SELECT pg_stat_clear_snapshot()")
        val waiting = jdbc.queryForObject(BLOCKED_BEHIND, Int::class.java, holderPid)
        if (waiting != null && waiting >= count) return
        Thread.onSpinWait()
    }
    error("PID $holderPid 의 잠금 뒤에 줄 선 커넥션이 ${count}개 나타나지 않았습니다.")
}

private val BLOCKED_BEHIND = """
    WITH RECURSIVE behind(pid) AS (
        SELECT a.pid FROM pg_stat_activity a WHERE ?::int = ANY(pg_blocking_pids(a.pid))
        UNION
        SELECT a.pid FROM pg_stat_activity a JOIN behind b ON b.pid = ANY(pg_blocking_pids(a.pid))
    )
    SELECT count(*) FROM behind
""".trimIndent()
