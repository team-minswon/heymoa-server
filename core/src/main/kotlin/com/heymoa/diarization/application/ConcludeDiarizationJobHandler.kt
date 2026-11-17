package com.heymoa.diarization.application

import com.heymoa.diarization.application.event.DiarizationCompletedEvent
import com.heymoa.diarization.application.event.DiarizationFailedEvent
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationSegmentMapping
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.shared.application.ProductEventName
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Component
class ConcludeDiarizationJobHandler(
    private val jobRepository: DiarizationJobRepository,
    private val metrics: DiarizationMetrics,
    private val recordingPurge: RecordingPurgeHandler,
    private val events: ApplicationEventPublisher,
    private val productEvent: RecordNoteProductEventHandler,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun fail(job: DiarizationJob, reason: String?, productEventReason: String) {
        job.conclude(DiarizationOutcome.FAILED, reason)
        recordFailed(job, productEventReason)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun recordInterruptedSubmitFailure(job: DiarizationJob) {
        recordFailed(job, SUBMIT_LOST_REASON)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun complete(job: DiarizationJob, mapping: List<DiarizationSegmentMapping>, at: Instant) {
        job.completeMapping(mapping, at)
        record(job)
        events.publishEvent(DiarizationCompletedEvent(job.noteId))
        productEvent(ProductEventName.DIARIZATION_COMPLETED, job.noteId)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun concludeWithoutAudio(job: DiarizationJob) {
        job.conclude(DiarizationOutcome.SUCCEEDED)
        record(job)
    }

    private fun recordFailed(job: DiarizationJob, productEventReason: String) {
        record(job)
        events.publishEvent(DiarizationFailedEvent(job.noteId))
        productEvent(
            ProductEventName.DIARIZATION_FAILED,
            job.noteId,
            properties = mapOf("reason" to productEventReason),
        )
    }

    private fun record(job: DiarizationJob) {
        jobRepository.save(job)
        metrics.concluded(job)
        recordingPurge.requestPurge(job, RecordingPurgeHandler.Cause.CONCLUDED)
    }

    companion object {
        const val SUBMIT_LOST_REASON = "submit_lost"
    }
}
