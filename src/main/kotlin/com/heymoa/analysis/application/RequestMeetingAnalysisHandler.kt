package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.common.application.exception.AiResultInvalidException
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.proposal.domain.TranscriptAnalysisRunStatus
import com.heymoa.transcription.application.TranscriptionSessionRepository
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 회의 분석 요청 행을 보관하고 heymoa-ai 로 보냅니다. 회의 종료·화자 분리 완료·전사 반영 완료의 커밋 뒤 계기가 [request] 를,
 * 재요청이 [requestNow] 를 부릅니다.
 *
 * 전송이 실패하면 요청 행이 콜백 없이 남아 분석 상한이 지나면 흐름 상태가 분석 실패가 되고, 회의 시작자가 재요청합니다.
 * 스위퍼는 없습니다.
 */
@Component
class RequestMeetingAnalysisHandler(
    private val notes: NoteRepository,
    private val legacy: AnalysisJobQueryDao,
    private val requests: MeetingAnalysisRequestRepository,
    private val diarizations: DiarizationJobRepository,
    private val sources: MeetingAnalysisSourceQueryDao,
    private val sessions: TranscriptionSessionRepository,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val dispatch: DispatchMeetingAnalysisRequestHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 자동 계기. 노트마다 한 번, 원본이 준비됐을 때만 요청합니다. 회의가 끝났고, 화자 분리 잡이 없거나 성공했고, 종료 경계까지 발화가
     * 원장에 반영됐어야 합니다. 반영 전에 보관한 요청은 heymoa-ai 가 분석하지 못하므로 반영 완료 계기가 다시 부릅니다.
     * 요청 행을 만들었으면 그 ID, 아직 준비되지 않았거나 대상이 아니거나 요청이 이미 있으면 null 입니다.
     */
    fun request(noteId: String): String? {
        val note = notes.findById(noteId) ?: return null
        val requestedBy = note.meetingStartedById ?: return decline(noteId, "NO_STARTER")
        if (note.meetingStatus != MeetingStatus.ENDED) return decline(noteId, "NOT_ENDED", quiet = true)
        if (legacy.findLatestResultByNoteId(noteId) != null) return decline(noteId, "LEGACY_RESULT", quiet = true)
        // 종료가 스트림의 메모리 버퍼보다 먼저 커밋됐으면, 화자 분리 여부가 아직 결정되지 않았다.
        if (sessions.hasUnsealedMeetingEndedSession(noteId)) return decline(noteId, "UNSEALED_SESSION", quiet = true)
        if (requests.findLatestByNoteId(noteId) != null) return decline(noteId, "ALREADY_REQUESTED", quiet = true)
        val job = diarizations.findByNoteId(noteId)
        if (job != null && job.outcome == null) return decline(noteId, "DIARIZING", quiet = true)
        if (job != null && job.outcome != DiarizationOutcome.SUCCEEDED) {
            return decline(noteId, "DIARIZATION_NOT_SUCCEEDED(${job.outcome})")
        }
        val contents = sources.findByNoteId(noteId)
        if (contents.runs.any { it.status == TranscriptAnalysisRunStatus.IN_PROGRESS }) {
            return decline(noteId, "RUN_IN_PROGRESS")
        }
        firstUncovered(contents)?.let { return decline(noteId, "UNCOVERED($it)") }
        val requestId = TSID.Factory.getTsid().toString()
        val captured = capture.automatic(requestedBy, noteId, requestId)
        if (!captured) return decline(noteId, "ALREADY_REQUESTED", quiet = true)
        return dispatchCaptured(noteId, requestId)
    }

    private fun decline(noteId: String, reason: String, quiet: Boolean = false): String? {
        if (quiet) {
            log.debug("회의 분석 자동 요청 보류: noteId={}, reason={}", noteId, reason)
        } else {
            log.info("회의 분석 자동 요청 보류: noteId={}, reason={}", noteId, reason)
        }
        return null
    }

    /** 수동 재요청은 잠금 안에서 흐름을 다시 확인한 뒤 보관한다. */
    fun requestNowRetryable(requestedBy: String, noteId: String): String {
        val requestId = TSID.Factory.getTsid().toString()
        capture.retryable(requestedBy, noteId, requestId)
        return dispatchCaptured(noteId, requestId)
    }

    private fun dispatchCaptured(noteId: String, requestId: String): String {
        try {
            dispatch(requestId)
        } catch (error: AiResultInvalidException) {
            log.warn(
                "회의 분석 접수 응답 거절: noteId={}, requestId={}, rules={}, fields={}",
                noteId,
                requestId,
                error.rules,
                error.fields,
            )
        } catch (error: RuntimeException) {
            log.warn("회의 분석 전송 실패: noteId={}, requestId={}, reason={}", noteId, requestId, error.javaClass.simpleName)
        }
        return requestId
    }

    /** 1번부터 종료 경계까지 반영 구간으로 이어서 덮이지 않은 첫 발화 번호. 다 덮였으면 null. */
    private fun firstUncovered(contents: MeetingAnalysisSource.Contents): Long? {
        val boundary = contents.utterances.maxOfOrNull { it.sequence } ?: return null
        val covering = contents.runs.filter { it.status in COVERING }
        var next = 1L
        for (run in covering.sortedBy { it.fromSequence }) {
            if (run.fromSequence > next) break
            next = maxOf(next, run.toSequence + 1)
        }
        return next.takeIf { it <= boundary }
    }

    private companion object {
        // heymoa-ai meeting_readiness._READ_PAIRS 와 같아야 한다. 어긋나면 자동 분석이 조용히 멈춘다.
        val COVERING = setOf(
            TranscriptAnalysisRunStatus.APPLIED,
            TranscriptAnalysisRunStatus.PARTIAL_RECORDED,
            TranscriptAnalysisRunStatus.REJECTED_OUTPUT,
        )
    }
}
