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

/**
 * 회의 뒤 분석 흐름 상태를 원본 사실에서 계산합니다. 위에서부터 읽어 처음 맞는 것이 상태입니다(spec 「흐름 상태」 표).
 * 최신 요청만 보므로 늦게 온 옛 콜백은 상태를 되돌리지 않습니다.
 */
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

    /**
     * 종료한 뒤 [AnalysisProperties.requestTimeout] 이 지났는지. 요청 뒤 콜백을 기다리는 상한과 같은 값을 입력 준비에도 씁니다 — 종료부터
     * 분석 실패가 보이기까지가 요청이 있든 없든 같은 상한 안입니다. 고아 반영은 같은 상한으로 닫히므로(`RejectAbandonedTranscriptAnalysisRunsService`)
     * 대개 이보다 먼저 풀립니다.
     */
    private fun inputOverdue(noteId: String): Boolean {
        val endedAt = notes.findById(noteId)?.meetingEndedAt ?: return false
        return endedAt.plus(properties.requestTimeout).isBefore(clock.instant())
    }

    /** 자동 요청이 켜져 있고 종료한 지 [AnalysisProperties.autoRequestGrace] 안이면, 요청 행이 아직 없어도 곧 생기는 중입니다. */
    private fun inAutoRequestGrace(noteId: String): Boolean {
        if (!properties.autoRequest) return false
        val endedAt = notes.findById(noteId)?.meetingEndedAt ?: return false
        // 종료 시각이 시계가 어긋난 서버에서 기록돼 한참 미래라면 틈이 그만큼 길어져 직접 요청도 막힌다.
        // 태스크 사이의 작은 어긋남만 봐준다
        val elapsed = Duration.between(endedAt, clock.instant())
        return elapsed > CLOCK_SKEW.negated() && elapsed < properties.autoRequestGrace
    }

    /**
     * 흐름 상태와 영역별 진행입니다. 요청 A 가 요청한 영역은 그 원문에서 읽고, 판 2 요청 A 라면 담당 영역을 요청 B 와 화자
     * 분리에서 읽습니다. 요청 A 가 없으면 영역도 없습니다.
     */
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

    /** 흐름 상태를 정하는 요청입니다. RELATIONS 만 다시 보낸 요청은 흐름 상태를 바꾸지 않습니다. */
    private fun primary(noteId: String) = requests.findLatestPrimaryByNoteId(noteId)

    private fun latestRelations(noteId: String) =
        requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.RELATIONS)

    /** 현재 요약 요청보다 오래된 영역 결과는 새 검토의 제안으로 사용하지 않습니다. */
    fun currentRequest(noteId: String, region: MeetingAnalysisRegion): MeetingAnalysisRequest? {
        val primary = primary(noteId) ?: return null
        // 삭제로 무효인 회의 간 연결은 전용 조회에서 격리합니다. 독립 프로젝트 항목의 검토 제안은 유지합니다.
        return requests.findLatestByNoteIdRequesting(noteId, region)?.takeIf { it.isNotOlderThan(primary) }
    }

    /**
     * 현재 주기의 프로젝트 대비가 아직 답하지 않았는지 봅니다. 화자 분리를 기다리는 첫 요청 B 도 포함합니다.
     * 화자 분리가 없거나 실패해 관계를 건너뛰는 회의는 기다리지 않습니다.
     */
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

    /**
     * 프로젝트 대비를 다시 요청할 만한지 봅니다. 판 2 요청 A 가 검토 가능이고, 가장 최근에 RELATIONS 를 요청한 요청에서 그 영역이
     * 실패했으며, 입력 한도나 제공사 차단으로 실패한 것이 아니어야 합니다. 같은 입력은 다시 실패하기 때문입니다.
     */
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
        /** 종료를 기록한 태스크와 조회하는 태스크의 시계가 이만큼까지 어긋나도 틈 안으로 본다. */
        val CLOCK_SKEW: Duration = Duration.ofSeconds(1)

        val CORE_REGIONS = setOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS)

        /** heymoa-ai 가 입력이 영역 한도를 넘었을 때 내는 실패 코드입니다. */
        const val INPUT_TOO_LARGE = "INPUT_TOO_LARGE"
    }
}
