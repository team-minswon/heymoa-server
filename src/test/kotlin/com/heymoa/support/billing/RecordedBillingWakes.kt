package com.heymoa.support.billing

import com.heymoa.billing.application.BillingExecuteWakePort
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

/**
 * 실행 tick 깨우기 포트 대역. 실제 어댑터(`BillingTickScheduler`)는 실행 tick 을 풀에 얹어 시험이 직접 부르는 tick 과 겨루므로 갈아 끼운다.
 * 깨울 때마다 [probe] 를 **다른 스레드(다른 연결)** 에서 돌려 결과를 [seen] 에 쌓는다 — 커밋 전이면 그 연결에서 새 행이 안 보인다.
 */
class RecordedBillingWakes : BillingExecuteWakePort {
    @Volatile
    var probe: () -> Any = {}

    val seen = ConcurrentLinkedQueue<Any>()

    override fun wake() {
        seen += CompletableFuture.supplyAsync { probe() }.get(10, TimeUnit.SECONDS)
    }

    fun reset() {
        probe = {}
        seen.clear()
    }
}
