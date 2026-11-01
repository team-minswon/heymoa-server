package com.heymoa.support.concurrent

import org.springframework.jdbc.core.JdbcTemplate
import java.util.concurrent.TimeUnit

/**
 * 다른 커넥션 [count] 개가 잠금을 기다리기 시작할 때까지. 고정 대기 대신 DB 가 보는 상태(`pg_stat_activity`)로 판정합니다.
 *
 * 「작업이 아직 안 끝났다」는 줄을 섰다는 증거가 아닙니다 — 스레드가 늦게 떠도 같은 결과입니다. 잠금 대기를 확인해야 그 작업이
 * 잠금 앞의 일을 다 마치고 줄에 섰다고 말할 수 있습니다. 10초 안에 안 나타나면 실패합니다.
 *
 * **매번 통계 스냅샷을 비웁니다.** `pg_stat_activity` 는 트랜잭션 안에서 처음 읽은 값을 그 트랜잭션 끝까지 돌려줍니다. 잠금을 쥔
 * 트랜잭션 안에서 부르면(그 트랜잭션의 커넥션으로 읽게 됩니다) 비우지 않는 한 뒤에 줄 선 커넥션이 영영 안 보입니다.
 */
fun awaitLockWaiters(jdbc: JdbcTemplate, count: Int = 1) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (System.nanoTime() < deadline) {
        jdbc.execute("SELECT pg_stat_clear_snapshot()")
        val waiting = jdbc.queryForObject(
            "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND datname = current_database()",
            Int::class.java,
        )
        if (waiting != null && waiting >= count) return
        Thread.onSpinWait()
    }
    error("잠금을 기다리는 커넥션이 ${count}개 나타나지 않았습니다.")
}
