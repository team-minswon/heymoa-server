package com.heymoa.support.billing

import com.heymoa.billing.application.BillingExecuteWakePort
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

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
