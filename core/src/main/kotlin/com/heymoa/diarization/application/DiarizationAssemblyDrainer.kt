package com.heymoa.diarization.application

import org.slf4j.LoggerFactory
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

/**
 * 조립을 실행기에서 돌리고, 밀린 잡이 있는 동안은 쉬지 않고 다음 잡을 집는다 (APP-749).
 *
 * 예전에는 스케줄러가 한 주기에 잡 하나를 조립하고 다음 주기(10초)까지 쉬어서, 회의가 몰려 끝나면
 * 뒤쪽 회의가 조립 시간이 아니라 쉬는 시간만큼 줄을 섰다.
 *
 * **깨움은 신호일 뿐이고 잡의 정본은 `diarization_jobs` 행이다.** 깨움이 새거나(커밋 뒤 죽음),
 * 상한에 막혀 버려져도 스케줄러가 같은 곳을 깨우므로 잡은 남지 않는다. 그래서 동시 수가 찬 순간
 * 도착한 깨움은 세지 않고 버린다 — 도는 쪽이 끝나기 전에 집을 것이다.
 *
 * 시계도 스레드도 이 클래스 밖에 있다. [executor] 와 [assemble] 을 주입받으므로 순서를 손으로
 * 진행하는 테스트가 된다.
 *
 * @param assemble 잡 하나를 집어 처리했으면 `true`. 집을 잡이 없거나 이번엔 미뤘으면 `false` 라 멈춘다.
 */
class DiarizationAssemblyDrainer(
    private val executor: Executor,
    private val concurrency: Int,
    private val assemble: () -> Boolean,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val running = AtomicInteger()

    /** 스케줄러가 주기마다 깨우므로 같은 실패가 이어지면 주기마다 한 줄이다. 유형이 바뀔 때만 적는다. */
    @Volatile
    private var lastFailure: String? = null

    fun wake() {
        if (!reserve()) return
        try {
            executor.execute(::drain)
        } catch (exception: RejectedExecutionException) {
            // 셧다운 중이다. 자리를 돌려 둬야 다음 깨움이 얹을 수 있다.
            running.decrementAndGet()
            log.warn("화자 분리 조립 예약 거절: reason=executor_rejected")
        }
    }

    private fun reserve(): Boolean {
        while (true) {
            val now = running.get()
            if (now >= concurrency) return false
            if (running.compareAndSet(now, now + 1)) return true
        }
    }

    private fun drain() {
        try {
            while (!Thread.currentThread().isInterrupted && assemble()) {
                // 밀린 잡이 남아 있는 동안 쉬지 않는다
            }
            lastFailure = null
        } catch (exception: Exception) {
            // 잡을 집는 자리(DB)가 아프다. 던지면 실행기 스레드의 처리 안 된 예외로 남는다.
            // 다음 깨움에 다시 도는 재시도 가능한 실패라 WARN 이고, 같은 유형은 한 번만 적는다
            val type = exception.javaClass.simpleName
            if (type != lastFailure) log.warn("화자 분리 조립 루프 중단: exception={}", type)
            lastFailure = type
        } finally {
            running.decrementAndGet()
        }
    }
}
