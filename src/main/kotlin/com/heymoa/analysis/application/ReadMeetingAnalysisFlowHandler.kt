package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.diarization.application.DiarizationJobRepository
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
    private val diarizations: DiarizationJobRepository,
    private val sessions: TranscriptionSessionRepository,
    private val properties: AnalysisProperties,
    private val clock: Clock,
) {
    operator fun invoke(noteId: String): MeetingAnalysisFlowStatus {
        if (legacy.findLatestResultByNoteId(noteId) != null) return MeetingAnalysisFlowStatus.NOT_APPLICABLE
        if (reviews.findByNoteId(noteId)?.approvalId != null) return MeetingAnalysisFlowStatus.CONFIRMED
        val latest = requests.findLatestByNoteId(noteId)
        val callback = latest?.callbackBody
        if (callback != null) {
            return if (receipts.stored(callback).toReceipt().relationsSucceeded) {
                MeetingAnalysisFlowStatus.REVIEWABLE
            } else {
                MeetingAnalysisFlowStatus.ANALYSIS_FAILED
            }
        }
        if (latest?.rejectedAt != null) return MeetingAnalysisFlowStatus.ANALYSIS_FAILED
        if (latest != null) {
            val expired = latest.createdAt.plus(properties.requestTimeout).isBefore(clock.instant())
            return if (expired) MeetingAnalysisFlowStatus.ANALYSIS_FAILED else MeetingAnalysisFlowStatus.ANALYZING
        }
        if (sessions.hasUnsealedMeetingEndedSession(noteId)) return MeetingAnalysisFlowStatus.DIARIZING
        val job = diarizations.findByNoteId(noteId)
        if (job?.outcome == DiarizationOutcome.FAILED) return MeetingAnalysisFlowStatus.ANALYSIS_FAILED
        val ended = notes.findById(noteId)?.meetingStatus == MeetingStatus.ENDED
        val diarized = job == null || job.outcome == DiarizationOutcome.SUCCEEDED
        return if (ended && diarized) MeetingAnalysisFlowStatus.NOT_REQUESTED else MeetingAnalysisFlowStatus.DIARIZING
    }
}
