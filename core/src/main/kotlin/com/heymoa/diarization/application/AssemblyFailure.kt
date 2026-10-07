package com.heymoa.diarization.application

import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.nio.channels.ClosedByInterruptException

/** 조립 실패의 분류. 입력만 읽고 스레드의 인터럽트 표시를 건드리지 않는다. */
sealed interface AssemblyFailure {
    data class CircuitOpen(val breakerName: String) : AssemblyFailure

    data object Interrupted : AssemblyFailure

    data object Other : AssemblyFailure

    companion object {
        private const val MAX_CAUSE_DEPTH = 10

        fun classify(failure: Throwable): AssemblyFailure = when {
            failure is CallNotPermittedException -> CircuitOpen(failure.causingCircuitBreakerName)
            failure.isInterruption() -> Interrupted
            else -> Other
        }

        /**
         * S3·파이프 읽기는 인터럽트를 자기 예외로 감싸 던지므로 원인 사슬 전체를 본다.
         * **[SocketTimeoutException] 은 [InterruptedIOException] 의 하위 클래스지만 종료 신호가 아니다.** 종료로 오인하면
         * 업체가 받은 뒤 응답만 늦은 제출을 lease 를 놓고 다시 제출해 중복 과금한다.
         */
        private fun Throwable.isInterruption(): Boolean = generateSequence(this) {
            it.cause
        }.take(MAX_CAUSE_DEPTH).any {
            it is InterruptedException ||
                it is ClosedByInterruptException ||
                (it is InterruptedIOException && it !is SocketTimeoutException)
        }
    }
}
