package com.heymoa.support.concurrent

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** `newFixedThreadPool` 의 스레드는 비-데몬이라 매달리면 JVM 이 안 끝나서 모든 기다림에 시한을 둡니다. `shutdown()` 은 인터럽트를 안 보내 `shutdownNow` 로 닫습니다. */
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
