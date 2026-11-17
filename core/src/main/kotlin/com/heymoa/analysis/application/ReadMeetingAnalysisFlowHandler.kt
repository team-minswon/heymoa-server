package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.diarization.application.DiarizationViewQueryDao
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

@Component
class ReadMeetingAnalysisFlowHandler(
    private val notes: NoteRepository,
    private val legacy: AnalysisJobQueryDao,
    private val reviews: MeetingReviewRepository,
    private val requests: MeetingAnalysisRequestRepository,
    private val receipts: MeetingAnalysisResponseReadPort,
    private val diarizations: DiarizationViewQueryDao,
    private val input: CheckMeetingAnalysisInputHandler,
    private val properties: AnalysisProperties,
    private val clock: Clock,
) {
    operator fun invoke(noteId: String): MeetingAnalysisFlowStatus = FlowLadder.decide(
        hasLegacyResult = { legacy.findLatestResultByNoteId(noteId) != null },
        confirmed = { reviews.findByNoteId(noteId)?.approvalId != null },
        latestRequestStatus = { primary(noteId)?.let(::statusOf) },
        noteEnded = { notes.findById(noteId)?.meetingStatus == MeetingStatus.ENDED },
        inputPending = { input.pending(noteId) != null },
        inputOverdue = { inputOverdue(noteId) },
        inAutoRequestGrace = { inAutoRequestGrace(noteId) },
    )

    private fun inputOverdue(noteId: String): Boolean {
        val endedAt = notes.findById(noteId)?.meetingEndedAt ?: return false
        return endedAt.plus(properties.requestTimeout).isBefore(clock.instant())
    }

    private fun inAutoRequestGrace(noteId: String): Boolean {
        if (!properties.autoRequest) return false
        val endedAt = notes.findById(noteId)?.meetingEndedAt ?: return false
        val elapsed = Duration.between(endedAt, clock.instant())
        return elapsed > CLOCK_SKEW.negated() && elapsed < properties.autoRequestGrace
    }

    fun flow(noteId: String): MeetingAnalysisFlow {
        val primary = primary(noteId) ?: return MeetingAnalysisFlow(invoke(noteId), emptyList())
        val regions = primary.requestedRegions.map { region ->
            val source = if (region == MeetingAnalysisRegion.RELATIONS) latestRelations(noteId) ?: primary else primary
            MeetingAnalysisFlow.Region(region, stateOf(source, region))
        }
        if (primary.legacy) return MeetingAnalysisFlow(invoke(noteId), regions)
        val progress by lazy { diarizationProgress(noteId) }
        val deferred = listOf(MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegion.ITEM_ENRICHMENT)
            .filter { it !in primary.requestedRegions }
            .map { region ->
                val request = requests.findLatestByNoteIdRequesting(noteId, region)
                    ?.takeIf { it.isNotOlderThan(primary) }
                val state = request?.let { stateOf(it, region) } ?: when (progress) {
                    DiarizationProgress.ABSENT, DiarizationProgress.FAILED -> MeetingAnalysisRegionState.SKIPPED
                    DiarizationProgress.RUNNING, DiarizationProgress.SUCCEEDED -> MeetingAnalysisRegionState.PENDING
                }
                MeetingAnalysisFlow.Region(region, state)
            }
        return MeetingAnalysisFlow(invoke(noteId), regions + deferred)
    }

    private fun primary(noteId: String) = requests.findLatestPrimaryByNoteId(noteId)

    private fun latestRelations(noteId: String) =
        requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.RELATIONS)

    fun currentRequest(noteId: String, region: MeetingAnalysisRegion): MeetingAnalysisRequest? {
        val primary = primary(noteId) ?: return null
        return requests.findLatestByNoteIdRequesting(noteId, region)?.takeIf { it.isNotOlderThan(primary) }
    }

    fun relationsPending(noteId: String): Boolean {
        val primary = primary(noteId) ?: return false
        val latest = latestRelations(noteId)?.takeIf { it.isNotOlderThan(primary) }
        if (latest != null) {
            return stateOf(latest, MeetingAnalysisRegion.RELATIONS) == MeetingAnalysisRegionState.PENDING
        }
        if (primary.legacy || MeetingAnalysisRegion.RELATIONS in primary.requestedRegions) return false
        return when (diarizationProgress(noteId)) {
            DiarizationProgress.RUNNING, DiarizationProgress.SUCCEEDED -> true
            DiarizationProgress.ABSENT, DiarizationProgress.FAILED -> false
        }
    }

    fun relationsRetryable(noteId: String): Boolean {
        val primary = primary(noteId) ?: return false
        if (primary.legacy || statusOf(primary) == MeetingAnalysisFlowStatus.ANALYSIS_FAILED) return false
        val latest = latestRelations(noteId)?.takeIf { it.isNotOlderThan(primary) } ?: return false
        if (stateOf(latest, MeetingAnalysisRegion.RELATIONS) != MeetingAnalysisRegionState.FAILED) return false
        val relations = latest.callbackBody?.let { body ->
            receipts.stored(body).regions.singleOrNull { it.region == MeetingAnalysisRegion.RELATIONS }
        }
        return relations?.error?.code !in setOf(INPUT_TOO_LARGE, "MODERATION_BLOCKED")
    }

    private fun stateOf(request: MeetingAnalysisRequest, region: MeetingAnalysisRegion): MeetingAnalysisRegionState {
        if (request.inputInvalidated &&
            region == MeetingAnalysisRegion.RELATIONS
        ) {
            return MeetingAnalysisRegionState.FAILED
        }
        val settled = request.callbackBody?.let { receipts.stored(it).regions.singleOrNull { r -> r.region == region } }
        return when (settled?.status) {
            MeetingRegionStatus.SUCCEEDED -> MeetingAnalysisRegionState.SUCCEEDED
            MeetingRegionStatus.FAILED -> MeetingAnalysisRegionState.FAILED
            else -> if (stopped(request)) MeetingAnalysisRegionState.FAILED else MeetingAnalysisRegionState.PENDING
        }
    }

    private fun stopped(request: MeetingAnalysisRequest) = request.inputInvalidated || request.rejectedAt != null ||
        request.expired(properties.requestTimeout, clock.instant())

    private fun diarizationProgress(noteId: String): DiarizationProgress {
        val job = diarizations.jobStatus(noteId) ?: return DiarizationProgress.ABSENT
        return when (job.outcome) {
            null -> DiarizationProgress.RUNNING
            DiarizationOutcome.SUCCEEDED -> DiarizationProgress.SUCCEEDED
            DiarizationOutcome.FAILED -> DiarizationProgress.FAILED
        }
    }

    fun statusOf(request: MeetingAnalysisRequest): MeetingAnalysisFlowStatus {
        val receipt = request.callbackBody?.let { receipts.stored(it).toReceipt() }
        val settled = receipt?.regions.orEmpty()
        if (receipt?.status == MeetingAnalysisStatus.TERMINAL) {
            val core = settled.filter { it.region in CORE_REGIONS }
            val failed = core.isNotEmpty() && core.all { it.status == MeetingRegionStatus.FAILED }
            return if (failed) MeetingAnalysisFlowStatus.ANALYSIS_FAILED else MeetingAnalysisFlowStatus.REVIEWABLE
        }
        if (!stopped(request)) return MeetingAnalysisFlowStatus.ANALYZING
        val summaryReady = settled.any {
            it.region == MeetingAnalysisRegion.SUMMARY && it.status == MeetingRegionStatus.SUCCEEDED
        }
        return if (summaryReady) MeetingAnalysisFlowStatus.REVIEWABLE else MeetingAnalysisFlowStatus.ANALYSIS_FAILED
    }

    private companion object {
        val CLOCK_SKEW: Duration = Duration.ofSeconds(1)

        val CORE_REGIONS = setOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS)

        /** heymoa-ai 가 입력이 영역 한도를 넘었을 때 내는 실패 코드입니다. */
        const val INPUT_TOO_LARGE = "INPUT_TOO_LARGE"
    }
}
