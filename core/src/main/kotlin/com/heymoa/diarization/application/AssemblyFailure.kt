package com.heymoa.diarization.application

import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.nio.channels.ClosedByInterruptException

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

        // `SocketTimeoutException` 은 `InterruptedIOException` 의 하위 클래스지만 종료 신호가 아닙니다.
        private fun Throwable.isInterruption(): Boolean = generateSequence(this) {
            it.cause
        }.take(MAX_CAUSE_DEPTH).any {
            it is InterruptedException ||
                it is ClosedByInterruptException ||
                (it is InterruptedIOException && it !is SocketTimeoutException)
        }
    }
}
