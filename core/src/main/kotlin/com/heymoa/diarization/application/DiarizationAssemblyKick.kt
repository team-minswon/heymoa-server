package com.heymoa.diarization.application

import com.heymoa.diarization.application.event.DiarizationJobCreatedEvent
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
@ConditionalOnProperty("diarization.assemble-kick", havingValue = "true", matchIfMissing = true)
class DiarizationAssemblyKick(private val drainer: DiarizationAssemblyDrainer) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: DiarizationJobCreatedEvent) = drainer.wake()
}
