package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisRequestCapturedEvent
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisOutboxEvent
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.diarization.application.DiarizationViewQueryDao
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class CaptureMeetingAnalysisRequestHandler(
    private val reader: ReadMeetingAnalysisSourceHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val payloads: MeetingAnalysisPayloadPort,
    private val lifecycle: MeetingAnalysisLifecycle,
    private val notes: NoteRepository,
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val outbox: OutboxEventRepository,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val diarizations: DiarizationViewQueryDao,
    private val properties: AnalysisProperties,
    private val priorNotes: ReadPriorNotesHandler,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    private val projects: ProjectReader,
    private val input: CheckMeetingAnalysisInputHandler,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(userId: String, noteId: String, requestId: String): String {
        lockSource(noteId)
        return capture(userId, noteId, requestId, MeetingAnalysisStage.LEGACY)
    }

    private fun lockSource(noteId: String) {
        val note = notes.findById(noteId) ?: throw NoteNotFoundException()
        projects.findByIdForUpdate(note.projectId) ?: throw ProjectNotFoundException()
        notes.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, propagation = Propagation.REQUIRES_NEW)
    fun automatic(userId: String, noteId: String, requestId: String, stage: MeetingAnalysisStage): Boolean {
        lockSource(noteId)
        val primary = requests.findLatestPrimaryByNoteId(noteId)
        val ready = when (stage) {
            MeetingAnalysisStage.ITEM_ENRICHMENT ->
                primary != null && !primary.legacy &&
                    requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.ITEM_ENRICHMENT)
                        ?.let { it.isNotOlderThan(primary) } != true

            MeetingAnalysisStage.RELATIONS_RETRY ->
                diarizations.jobStatus(noteId)?.outcome == DiarizationOutcome.SUCCEEDED &&
                    flow.relationsRetryable(noteId) &&
                    requests.countRelationsRetries(noteId) < properties.relationsRetryAttempts

            MeetingAnalysisStage.SUMMARY_FIRST -> primary == null && input.pending(noteId) == null

            else -> primary == null
        }
        if (!ready) return false
        val requestedStage = if (stage == MeetingAnalysisStage.ITEM_ENRICHMENT &&
            MeetingAnalysisRegion.RELATIONS in primary?.requestedRegions.orEmpty()
        ) {
            enrichmentStage(flow.flow(noteId))
        } else {
            stage
        }
        capture(userId, noteId, requestId, requestedStage)
        return true
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, propagation = Propagation.REQUIRES_NEW)
    fun retryable(userId: String, noteId: String, requestId: String): String {
        lockSource(noteId)
        return when (val decision = retryDecision(noteId, flow.flow(noteId))) {
            is RetryDecision.Accept -> capture(userId, noteId, requestId, decision.stage)
            is RetryDecision.Reject -> throw MeetingAnalysisRequestConflictException(decision.reason)
        }
    }

    fun retryDecision(noteId: String, current: MeetingAnalysisFlow): RetryDecision = when {
        current.status in RETRYABLE || (current.status == MeetingAnalysisFlowStatus.DIARIZING && ended(noteId)) ->
            when {
                input.pending(noteId) != null -> RetryDecision.Reject(MeetingAnalysisConflictReason.INPUT_NOT_READY)
                current.status !in RETRYABLE -> RetryDecision.Reject(MeetingAnalysisConflictReason.FLOW_NOT_RETRYABLE)
                else -> RetryDecision.Accept(MeetingAnalysisStage.SUMMARY_FIRST)
            }

        current.status == MeetingAnalysisFlowStatus.REVIEWABLE && enrichmentRetryable(noteId, current) ->
            RetryDecision.Accept(enrichmentStage(current))

        current.status == MeetingAnalysisFlowStatus.REVIEWABLE && flow.relationsRetryable(noteId) &&
            diarizations.jobStatus(noteId)?.outcome == DiarizationOutcome.SUCCEEDED ->
            RetryDecision.Accept(MeetingAnalysisStage.RELATIONS_RETRY)

        else -> RetryDecision.Reject(MeetingAnalysisConflictReason.FLOW_NOT_RETRYABLE)
    }

    sealed interface RetryDecision {
        data class Accept(val stage: MeetingAnalysisStage) : RetryDecision

        data class Reject(val reason: MeetingAnalysisConflictReason) : RetryDecision
    }

    private fun ended(noteId: String) = notes.findById(noteId)?.meetingStatus == MeetingStatus.ENDED

    private fun enrichmentStage(current: MeetingAnalysisFlow): MeetingAnalysisStage {
        val relationsSucceeded = current.regions.any {
            it.region == MeetingAnalysisRegion.RELATIONS && it.state == MeetingAnalysisRegionState.SUCCEEDED
        }
        return if (relationsSucceeded) {
            MeetingAnalysisStage.ITEM_ENRICHMENT_RETRY
        } else {
            MeetingAnalysisStage.ITEM_ENRICHMENT
        }
    }

    private fun enrichmentRetryable(noteId: String, current: MeetingAnalysisFlow): Boolean {
        val state = current.regions.singleOrNull { it.region == MeetingAnalysisRegion.ITEM_ENRICHMENT }?.state
        val diarized = diarizations.jobStatus(noteId)?.outcome == DiarizationOutcome.SUCCEEDED
        val primary = requests.findLatestPrimaryByNoteId(noteId)
        val sent = requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.ITEM_ENRICHMENT)
            ?.let { primary != null && it.isNotOlderThan(primary) } == true
        val twoPhase = primary?.legacy == false
        return twoPhase && diarized &&
            (state == MeetingAnalysisRegionState.FAILED || (state == MeetingAnalysisRegionState.PENDING && !sent))
    }

    private fun capture(userId: String, noteId: String, requestId: String, stage: MeetingAnalysisStage): String {
        val prior = if (stage.schemaVersion != null &&
            stage.regions.any { it == MeetingAnalysisRegion.SUMMARY || it == MeetingAnalysisRegion.RELATIONS }
        ) {
            priorNotes.read(noteId)
        } else {
            emptyList()
        }
        val body = payloads.create(requestId, reader(userId, noteId), userId, stage, prior)
        requests.save(MeetingAnalysisRequest.create(requestId, noteId, userId, body, stage.regions))
        val now = clock.instant()
        outbox.save(
            OutboxEvent.of(
                eventType = MeetingAnalysisOutboxEvent.MEETING_ANALYSIS_REQUESTED.name,
                aggregateId = requestId,
                payload = mapOf("requestId" to requestId, "noteId" to noteId, "requestedAt" to now.toString()),
                now = now,
            ),
        )
        lifecycle.captured(requestId, noteId)
        changed(noteId)
        events.publishEvent(MeetingAnalysisRequestCapturedEvent(noteId, stage))
        return body
    }

    private companion object {
        val RETRYABLE = setOf(MeetingAnalysisFlowStatus.ANALYSIS_FAILED, MeetingAnalysisFlowStatus.NOT_REQUESTED)
    }
}
