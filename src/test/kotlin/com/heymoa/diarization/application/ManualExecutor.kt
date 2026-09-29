package com.heymoa.diarization.application

import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/** 얹힌 일을 쌓아 두고 테스트가 하나씩 돌린다. 스레드도 시계도 없다. */
class ManualExecutor : Executor {
    val pending = ArrayDeque<Runnable>()
    var reject = false

    override fun execute(command: Runnable) {
        if (reject) throw RejectedExecutionException("가득 참")
        pending.addLast(command)
    }

    fun runNext() = pending.removeFirst().run()
}
