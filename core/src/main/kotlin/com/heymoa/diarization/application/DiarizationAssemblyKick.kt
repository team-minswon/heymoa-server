package com.heymoa.diarization.application

import com.heymoa.diarization.application.event.DiarizationJobCreatedEvent
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 잡을 만든 트랜잭션이 커밋된 직후 조립 실행기를 깨운다 (APP-749).
 *
 * **커밋 뒤에 깨우는 이유**: 잡 행이 커밋되기 전에 깨우면 조립기가 아직 안 보이는 행을 집으러 갔다가
 * 빈손으로 돌아온다. **알림이 새는 경우**(커밋 뒤 죽음)는 스케줄러가 같은 실행기를 깨워 줍는다 —
 * 이 신호는 잃어도 되는 지연 단축이다. 요청 스레드는 실행기에 얹기만 하고 조립은 기다리지 않는다.
 *
 * `diarization.assemble-kick` 이 `false` 면 빈이 뜨지 않는다. 검사는 커밋 직후 배경 조립이 잡 상태를
 * 바꾸는 것을 막으려고 끈다.
 */
@Component
@ConditionalOnProperty("diarization.assemble-kick", havingValue = "true", matchIfMissing = true)
class DiarizationAssemblyKick(private val drainer: DiarizationAssemblyDrainer) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: DiarizationJobCreatedEvent) = drainer.wake()
}
