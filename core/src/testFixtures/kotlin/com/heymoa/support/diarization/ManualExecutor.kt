package com.heymoa.support.diarization

import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

class ManualExecutor : Executor {
    val pending = ArrayDeque<Runnable>()
    var reject = false

    override fun execute(command: Runnable) {
        if (reject) throw RejectedExecutionException("가득 참")
        pending.addLast(command)
    }

    fun runNext() = pending.removeFirst().run()
}
