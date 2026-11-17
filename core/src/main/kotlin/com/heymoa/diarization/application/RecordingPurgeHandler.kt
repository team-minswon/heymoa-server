package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutboxEvent
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.infra.DiarizationProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

@Component
class RecordingPurgeHandler(
    private val outboxEvents: OutboxEventRepository,
    private val properties: DiarizationProperties,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun requestPurge(job: DiarizationJob, cause: Cause) {
        outboxEvents.save(event(job, cause))
        if (cause == Cause.CONCLUDED) {
            outboxEvents.save(
                event(job, cause).also {
                    it.deferUntil(clock.instant().plus(properties.leaseDuration).plus(LATE_UPLOAD_MARGIN))
                },
            )
        }
    }

    private fun event(job: DiarizationJob, cause: Cause): OutboxEvent {
        val now = clock.instant()
        return OutboxEvent.of(
            eventType = DiarizationOutboxEvent.NOTE_RECORDING_PURGE.name,
            aggregateId = job.noteId,
            payload = mapOf("jobId" to requireNotNull(job.id), "cause" to cause.code, "requestedAt" to now.toString()),
            now = now,
        )
    }

    enum class Cause(val code: String) {
        CONCLUDED("concluded"),
        LATE_AUDIO("late_audio"),
    }

    private companion object {
        val LATE_UPLOAD_MARGIN: Duration = Duration.ofMinutes(5)
    }
}
