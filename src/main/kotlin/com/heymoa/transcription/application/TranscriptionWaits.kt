package com.heymoa.transcription.application

import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * 전사가 기다리는 상한과 주기. 기본값이 운영 값이다 — 시험만 줄여 넣는다. 기다림을 지우지 않고 짧게 할 뿐이라 시한을 넘는
 * 갈래는 시험에서도 진짜로 시한을 넘는다.
 */
data class TranscriptionWaits(
    /** 적재·전사 스레드가 줄을 들여다보는 주기. 끝내라는 표시를 이 주기로 알아챈다. */
    val poll: Duration = Duration.ofMillis(250),
    /** 못 올린 오브젝트를 다시 올리기까지. */
    val uploadRetry: Duration = Duration.ofSeconds(1),
    /** stop·해제·드레인이 남은 소리를 올리려고 기다리는 상한. S3 는 호출당 15초 상한이 따로 있다. */
    val flush: Duration = Duration.ofSeconds(10),
    /** 끊김·밀려남·드레인 때 업체의 마지막 응답을 기다리는 상한. 그동안 회의 하나가 업체 칸 둘을 쓴다. */
    val providerFinish: Duration = Duration.ofSeconds(3),
    /**
     * 드레인에서 부착들이 차례로 옮기는 폭. ALB 는 드레인 신호 뒤 약 60초 동안 소켓을 살려 두므로 넉넉하다.
     * ponytail: 부착 수와 무관한 고정 폭이다. 태스크당 수백 부착이면 새 서버의 부착 처리량을 재고 늘린다.
     */
    val drainSpread: Duration = Duration.ofSeconds(3),
    /**
     * 드레인에서 부착마다 발화 끝(`<end>`)을 기다리는 상한. 말 도중에 넘기면 옛 스트림이 반쪽 단어를 확정한다.
     *
     * 드레인이 부착을 기다리는 시한은 [drainSpread] + max(이것, [handoverAttach] + [handoverCap]) + [flush] +
     * [providerFinish] 이고, `drainAll` 이 받은 남은 시간을 넘지 않는다. ECS 제어면 신호로 시작하면 SIGTERM 보다 약 55초
     * 앞이라 다 들어가지만, 컨텍스트 종료로만 알면 graceful shutdown(최대 20초)과 더해 stopTimeout 30초를 넘을 수 있다.
     */
    val drainEndpoint: Duration = Duration.ofSeconds(6),
    /** 브라우저는 소켓이 받는 대로 밀린 조각을 곧바로 민다. 드는 동안은 업체로 안 가므로 짧게 둔다. */
    val originChunkWait: Duration = Duration.ofSeconds(2),
    /** 마무리가 원점을 기다리는 상한. 가장 앞 조각 기다림에 행 쓰기 한 번 몫을 더했다. stop 은 S3 10초 + 업체 10초라 25초 안이다. */
    val originSettle: Duration = originChunkWait.plusSeconds(3),
    /** 옛 서버가 겹쳐서 넘기며 reattach 뒤 새 부착을 기다리는 상한. 넘으면 옛 스트림을 마무리하고 그 끝에서 자른다. */
    val handoverAttach: Duration = Duration.ofSeconds(5),
    /** 새 부착이 붙은 뒤 이만큼 지난 소리의 `<end>` 에서 자른다. 갓 연 스트림은 첫 1초 남짓을 뭉갠다. */
    val handoverContext: Duration = Duration.ofSeconds(3),
    /** 새 부착이 붙은 뒤 `<end>` 가 이때까지 안 오면 옛 스트림의 마지막 어절 앞에서 자른다. */
    val handoverCap: Duration = Duration.ofSeconds(16),
    /**
     * 새 부착이 옛 스트림의 자른 자리를 모른 채 기다리는 상한. 옛 서버가 자르기까지 최악은 새 부착 대기 + [handoverCap] + 마무리
     * [providerFinish] 다. 넘으면 옛 서버가 죽은 것으로 보고 가장 늦게 저장된 발화를 이음매로 쓰고 넘기기를 거둔다. 자른 자리를 안 뒤
     * 새 스트림이 이음매 너머를 확정하기를 기다리는 상한이기도 하다.
     */
    val handoverHold: Duration = Duration.ofSeconds(30),
    /**
     * 옛 스트림의 `<end>` 자리보다 새 스트림이 들은 끝이 이만큼 넘게 뒤처지면 새 스트림이 멈춘 것으로 보고 자르지 않는다. 새 부착이 들은
     * 끝을 세션 행에 알리고 옛 서버가 읽기까지 주기 둘(0.5초)과 업체 응답 지연(수백 ms)이 끼므로 그보다 넉넉히 둔다.
     */
    val handoverStall: Duration = Duration.ofSeconds(3),
    /** 드레인 시한 앞에 남기는 몫. 겹침은 이만큼 앞에서 자른다 — 멈춘 새 스트림 대신 옛 스트림을 마무리하는 [providerFinish] 가 들어간다. */
    val handoverReserve: Duration = providerFinish.plusSeconds(2),
) {
    /** 드레인이 부착들을 기다리는 시한. 식은 [drainEndpoint] 에 있다. */
    internal fun drainBudget(within: Duration): Duration = minOf(
        drainSpread.plus(maxOf(drainEndpoint, handoverAttach.plus(handoverCap))).plus(flush).plus(providerFinish),
        within,
    )

    /** [size] 부착 중 [index] 번째가 옮기기 전에 기다리는 몫. [drainSpread] 안에 고르게 흩는다. */
    internal fun drainSpreadMs(index: Int, size: Int): Long = drainSpread.toMillis() * index / size
}

/** [startedAtNanos]([System.nanoTime]) 뒤로 지난 ms. */
internal fun millisSince(startedAtNanos: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos)
