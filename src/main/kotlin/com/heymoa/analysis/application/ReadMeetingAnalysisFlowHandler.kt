package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisFlow
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRegionState
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.diarization.application.DiarizationViewQueryDao
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.TranscriptionSessionRepository
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 회의 뒤 분석 흐름 상태를 원본 사실에서 계산합니다. 위에서부터 읽어 처음 맞는 것이 상태입니다(spec 「흐름 상태」 표).
 * 최신 요청만 보므로 늦게 온 옛 콜백은 상태를 되돌리지 않습니다. 플래그([AnalysisProperties.twoPhase])가 꺼져 있으면 지금처럼
 * 화자 분리를 기다리는 단계가 사다리에 있습니다.
 */
@Component
class ReadMeetingAnalysisFlowHandler(
    private val notes: NoteRepository,
    private val legacy: AnalysisJobQueryDao,
    private val reviews: MeetingReviewRepository,
    private val requests: MeetingAnalysisRequestRepository,
    private val receipts: MeetingAnalysisResponseReader,
    private val diarizations: DiarizationViewQueryDao,
    private val sessions: TranscriptionSessionRepository,
    private val properties: AnalysisProperties,
    private val clock: Clock,
) {
    operator fun invoke(noteId: String): MeetingAnalysisFlowStatus = FlowLadder.decide(
        hasLegacyResult = { legacy.findLatestResultByNoteId(noteId) != null },
        confirmed = { reviews.findByNoteId(noteId)?.approvalId != null },
        latestRequestStatus = { primary(noteId)?.let(::statusOf) },
        hasUnsealedEndedSession = { sessions.hasUnsealedMeetingEndedSession(noteId) },
        diarization = { diarizationProgress(noteId) },
        noteEnded = { notes.findById(noteId)?.meetingStatus == MeetingStatus.ENDED },
        waitsForDiarization = !properties.twoPhase,
    )

    /**
     * 흐름 상태와 영역별 진행입니다. 요청 A 가 요청한 영역은 그 원문에서 읽고, 판 2 요청 A 라면 담당 영역을 요청 B 와 화자
     * 분리에서 읽습니다. 요청 A 가 없으면 영역도 없습니다.
     */
    fun flow(noteId: String): MeetingAnalysisFlow {
        val primary = primary(noteId) ?: return MeetingAnalysisFlow(invoke(noteId), emptyList())
        val regions = primary.requestedRegions.map { MeetingAnalysisFlow.Region(it, stateOf(primary, it)) }
        val enrichment = if (primary.legacy) {
            emptyList()
        } else {
            listOf(MeetingAnalysisFlow.Region(MeetingAnalysisRegion.ITEM_ENRICHMENT, enrichmentState(noteId)))
        }
        return MeetingAnalysisFlow(invoke(noteId), regions + enrichment)
    }

    /** 흐름 상태를 정하는 요청, 곧 RELATIONS 를 요청한 최신 요청입니다. 옛 요청과 판 2 요청 A 가 여기에 해당합니다. */
    private fun primary(noteId: String) = requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.RELATIONS)

    private fun enrichmentState(noteId: String): MeetingAnalysisRegionState {
        val request = requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.ITEM_ENRICHMENT)
        if (request != null) return stateOf(request, MeetingAnalysisRegion.ITEM_ENRICHMENT)
        return when (diarizationProgress(noteId)) {
            DiarizationProgress.ABSENT, DiarizationProgress.FAILED -> MeetingAnalysisRegionState.SKIPPED
            DiarizationProgress.RUNNING, DiarizationProgress.SUCCEEDED -> MeetingAnalysisRegionState.PENDING
        }
    }

    private fun stateOf(request: MeetingAnalysisRequest, region: MeetingAnalysisRegion): MeetingAnalysisRegionState {
        val settled = request.callbackBody?.let { receipts.stored(it).regions.singleOrNull { r -> r.region == region } }
        return when (settled?.status) {
            MeetingRegionStatus.SUCCEEDED -> MeetingAnalysisRegionState.SUCCEEDED
            MeetingRegionStatus.FAILED -> MeetingAnalysisRegionState.FAILED
            else -> if (stopped(request)) MeetingAnalysisRegionState.FAILED else MeetingAnalysisRegionState.PENDING
        }
    }

    private fun stopped(request: MeetingAnalysisRequest) =
        request.rejectedAt != null || request.expired(properties.requestTimeout, clock.instant())

    private fun diarizationProgress(noteId: String): DiarizationProgress {
        val job = diarizations.jobStatus(noteId) ?: return DiarizationProgress.ABSENT
        return when (job.outcome) {
            null -> DiarizationProgress.RUNNING
            DiarizationOutcome.SUCCEEDED -> DiarizationProgress.SUCCEEDED
            DiarizationOutcome.FAILED -> DiarizationProgress.FAILED
        }
    }

    /**
     * 요청 행 하나만 보고 정하는 상태(검토 가능, 분석 실패, 분석 중)입니다. 최신 요청이면 이것이 곧 흐름 상태이고, ai 가 본문을
     * 되받을 때([GetMeetingAnalysisRequestBodyService])도 이것이 분석 실패면 404 입니다. 한 함수로 두어 둘이 어긋나지 않습니다.
     *
     * 종결이면 검토 가능이고, 요청한 SUMMARY 와 RELATIONS 가 모두 실패했을 때만 분석 실패입니다. 종결 전에 거절되었거나 상한을
     * 넘겼다면 SUMMARY 가 이미 정해졌을 때만 검토 가능입니다. 화면에 나간 요약을 실패로 되돌리지 않기 위해서입니다.
     */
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
        val CORE_REGIONS = setOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS)
    }
}
