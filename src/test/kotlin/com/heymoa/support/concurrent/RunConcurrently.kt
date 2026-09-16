package com.heymoa.support.concurrent

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * [actions]를 각자 스레드에서 **동시에** 시작시키고 결과를 순서대로 모읍니다.
 *
 * 동시성 테스트가 증명하려는 것은 대개 「진짜 두 커넥션이 같은 행을 친다」입니다. 그러려면
 * 시작을 맞춰야 하는데, 게이트 없이 `submit`만 두 번 하면 순차로 끝나고도 통과합니다.
 *
 * **모든 기다림에 시한이 있습니다.** 시작 신호가 안 오거나 작업이 DB 락에 영영 막혀도 여기서
 * 끝납니다 — `newFixedThreadPool`의 스레드는 비-데몬이라 한 번 매달리면 **그 테스트만이 아니라
 * JVM이 안 끝나고**, CI는 스텝 타임아웃까지 로그를 한 줄도 안 냅니다.
 *
 * 어느 경로로 나가든 [java.util.concurrent.ExecutorService.shutdownNow]로 닫습니다. `shutdown()`은
 * 인터럽트를 안 보내 살아남은 작업이 커넥션을 계속 쥐는데, 테스트 풀이 5뿐이라 그 대가를 다음
 * 테스트가 치릅니다.
 *
 * 실패를 [Result]로 돌려주므로 「하나만 성공한다」와 「진 쪽이 무엇으로 졌나」를 같은 값에서 봅니다.
 */
fun <T> runConcurrently(vararg actions: () -> T, timeout: Duration = Duration.ofSeconds(20)): List<Result<T>> {
    require(actions.isNotEmpty()) { "동시에 돌릴 작업이 없습니다." }

    val millis = timeout.toMillis()
    val executor = Executors.newFixedThreadPool(actions.size)
    val ready = CountDownLatch(actions.size)
    val start = CountDownLatch(1)

    return try {
        val futures = actions.map { action ->
            executor.submit<Result<T>> {
                ready.countDown()
                check(start.await(millis, TimeUnit.MILLISECONDS)) { "시작 신호를 못 받았습니다." }
                runCatching(action)
            }
        }
        check(ready.await(millis, TimeUnit.MILLISECONDS)) { "모든 작업이 제때 시작선에 서지 못했습니다." }
        start.countDown()
        futures.map { it.get(millis, TimeUnit.MILLISECONDS) }
    } finally {
        executor.shutdownNow()
    }
}
