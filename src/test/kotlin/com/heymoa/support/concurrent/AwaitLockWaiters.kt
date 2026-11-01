package com.heymoa.support.concurrent

import org.springframework.jdbc.core.JdbcTemplate
import java.util.concurrent.TimeUnit

/** 이 [jdbc] 가 지금 쓰는 커넥션의 서버 PID. 트랜잭션 안에서 부르면 그 트랜잭션의 커넥션이다. */
fun backendPid(jdbc: JdbcTemplate): Int =
    requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java))

/**
 * [holderPid] 커넥션이 쥔 잠금 뒤에 다른 커넥션 [count] 개가 줄을 설 때까지. 고정 대기 대신 DB 가 보는 상태로 판정합니다.
 *
 * 「작업이 아직 안 끝났다」는 줄을 섰다는 증거가 아닙니다 — 스레드가 늦게 떠도 같은 결과입니다. 잠금 대기를 확인해야 그 작업이
 * 잠금 앞의 일을 다 마치고 줄에 섰다고 말할 수 있습니다. 같은 DB 의 관계없는 대기를 세지 않도록 `pg_blocking_pids()` 로
 * [holderPid] 에 막힌 커넥션만, 그리고 그 커넥션 뒤에 줄 선 커넥션(행 잠금 대기열은 앞의 대기자에게 막힌 것으로 보입니다)까지
 * 셉니다. 10초 안에 안 나타나면 실패합니다.
 *
 * **매번 통계 스냅샷을 비웁니다.** `pg_stat_activity` 는 트랜잭션 안에서 처음 읽은 값을 그 트랜잭션 끝까지 돌려줍니다. 잠금을 쥔
 * 트랜잭션 안에서 부르면 비우지 않는 한 뒤에 줄 선 커넥션이 영영 안 보입니다.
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
