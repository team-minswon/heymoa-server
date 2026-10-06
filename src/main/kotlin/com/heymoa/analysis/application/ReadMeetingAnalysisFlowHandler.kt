package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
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
 * 최신 요청만 보므로 늦게 온 옛 콜백은 상태를 되돌리지 않습니다.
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
        latestRequestStatus = {
            requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.RELATIONS)?.let(::statusOf)
        },
        hasUnsealedEndedSession = { sessions.hasUnsealedMeetingEndedSession(noteId) },
        diarization = { diarizationProgress(noteId) },
        noteEnded = { notes.findById(noteId)?.meetingStatus == MeetingStatus.ENDED },
    )

    private fun diarizationProgress(noteId: String): DiarizationProgress {
        val job = diarizations.jobStatus(noteId) ?: return DiarizationProgress.ABSENT
        return when (job.outcome) {
            null -> DiarizationProgress.RUNNING
            DiarizationOutcome.SUCCEEDED -> DiarizationProgress.SUCCEEDED
            DiarizationOutcome.FAILED -> DiarizationProgress.FAILED
        }
    }

    /**
     * 요청 행 하나만 보고 정하는 상태 — 검토 가능·분석 실패·분석 중. 최신 요청일 때 흐름 상태가 이것이고, ai 가 본문을
     * 되받을 때([GetMeetingAnalysisRequestBodyService])도 이것이 분석 실패면 404 다. 한 함수라 둘이 어긋나지 않는다.
     */
    fun statusOf(request: MeetingAnalysisRequest): MeetingAnalysisFlowStatus {
        val callback = request.callbackBody
        if (callback != null) {
            return if (receipts.stored(callback).toReceipt().relationsSucceeded) {
                MeetingAnalysisFlowStatus.REVIEWABLE
            } else {
                MeetingAnalysisFlowStatus.ANALYSIS_FAILED
            }
        }
        if (request.rejectedAt != null) return MeetingAnalysisFlowStatus.ANALYSIS_FAILED
        val expired = request.expired(properties.requestTimeout, clock.instant())
        return if (expired) MeetingAnalysisFlowStatus.ANALYSIS_FAILED else MeetingAnalysisFlowStatus.ANALYZING
    }
}
