package com.heymoa.transcription.application

import java.time.Duration
import java.util.concurrent.TimeUnit

data class TranscriptionWaits(
    val poll: Duration = Duration.ofMillis(250),
    val uploadRetry: Duration = Duration.ofSeconds(1),
    val flush: Duration = Duration.ofSeconds(10),
    val providerFinish: Duration = Duration.ofSeconds(3),
    /** ALB 는 드레인 신호 뒤 약 60초 동안 소켓을 살려 둡니다. */
    val drainSpread: Duration = Duration.ofSeconds(3),
    /** ECS 제어면 신호로 시작하면 SIGTERM 보다 약 55초 앞이고, 컨텍스트 종료로만 알면 종료 단계와 더해 stopTimeout 60초를 넘을 수 있습니다. */
    val drainEndpoint: Duration = Duration.ofSeconds(6),
    val originChunkWait: Duration = Duration.ofSeconds(2),
    val originSettle: Duration = originChunkWait.plusSeconds(3),
    val handoverAttach: Duration = Duration.ofSeconds(5),
    /** 업체의 갓 연 스트림은 첫 1초 남짓을 뭉갭니다. */
    val handoverContext: Duration = Duration.ofSeconds(3),
    val handoverCap: Duration = Duration.ofSeconds(16),
    val handoverHold: Duration = Duration.ofSeconds(30),
    val handoverStall: Duration = Duration.ofSeconds(3),
    val handoverReserve: Duration = providerFinish.plusSeconds(2),
) {
    fun drainBudget(within: Duration): Duration = minOf(
        drainSpread.plus(maxOf(drainEndpoint, handoverAttach.plus(handoverCap))).plus(flush).plus(providerFinish),
        within,
    )

    fun drainSpreadMs(index: Int, size: Int): Long = drainSpread.toMillis() * index / size
}

fun millisSince(startedAtNanos: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos)
