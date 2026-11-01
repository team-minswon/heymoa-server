package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.diarization.application.DiarizationViewQueryDao
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.ResolveMeetingAnalysisRequesterHandler
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.infra.AnalysisRequestMetrics
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 회의 분석 요청 행을 보관합니다. 회의 종료·화자 분리 완료·전사 반영 완료의 커밋 뒤 계기가 [request] 를,
 * 재요청이 [requestNowRetryable] 을 부릅니다. heymoa-ai 로 보내는 것은 같은 트랜잭션에 쓴 아웃박스 행입니다.
 *
 * 콜백이 분석 상한 안에 안 오면 흐름 상태가 분석 실패가 되고, 멤버가 재요청합니다.
 *
 * 자동 계기 셋은 요청자를 [ResolveMeetingAnalysisRequesterHandler] 로 매번 다시 풉니다. 회의 시작자가 떠났어도 지금 멤버인
 * 사람으로 접수되고, 그 사람이 본문의 `requestedBy` 가 됩니다.
 */
@Component
class RequestMeetingAnalysisHandler(
    private val notes: NoteRepository,
    private val legacy: AnalysisJobQueryDao,
    private val requests: MeetingAnalysisRequestRepository,
    private val diarizations: DiarizationViewQueryDao,
    private val input: CheckMeetingAnalysisInputHandler,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val requesters: ResolveMeetingAnalysisRequesterHandler,
    private val metrics: AnalysisRequestMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 자동 계기. 노트마다 한 번, 원본이 준비됐을 때만 요청합니다. 회의가 끝났고, 종료 경계까지 발화가 원장에 반영됐어야 합니다.
     * 화자 분리를 기다리지 않는 요청 A 입니다. 반영 전에 보관한 요청은 heymoa-ai 가 분석하지 못하므로 반영 완료 계기가 다시 부릅니다.
     * 요청 행을 만들었으면 그 ID, 아직 준비되지 않았거나 대상이 아니거나 요청이 이미 있으면 null 입니다.
     */
    fun request(noteId: String): String? {
        val note = notes.findById(noteId) ?: return null
        if (note.meetingStatus != MeetingStatus.ENDED) return decline(noteId, "NOT_ENDED", quiet = true)
        if (legacy.findLatestResultByNoteId(noteId) != null) return decline(noteId, "LEGACY_RESULT", quiet = true)
        if (requests.findLatestByNoteId(noteId) != null) return decline(noteId, "ALREADY_REQUESTED", quiet = true)
        // 반영 전에 굳힌 본문은 heymoa-ai 가 분석하지 못하므로, 준비 전이면 반영 완료·봉인 계기가 다시 부른다.
        // 여기는 사유를 남기고 일찍 빠지는 자리이고, 보관 여부는 [CaptureMeetingAnalysisRequestHandler.automatic] 의 잠금 안에서 다시 정한다
        input.pending(noteId)?.let {
            return decline(
                noteId,
                it.reason,
                quiet = it.reason == CheckMeetingAnalysisInputHandler.UNSEALED_SESSION,
                detail = it.detail,
            )
        }
        val requestedBy = requesters.resolve(note) ?: return decline(noteId, NO_REQUESTER)
        val requestId = TSID.Factory.getTsid().toString()
        val captured = captureAs(requestedBy, noteId, requestId, MeetingAnalysisStage.SUMMARY_FIRST)
        // 잠금 안의 재판정에서 졌습니다. 다른 계기가 먼저 보관했거나, 잠그기 전에 새 반영이 접수됐습니다
        if (!captured) return decline(noteId, "RECHECK_DECLINED", quiet = true)
        return requestId
    }

    /**
     * 요청 B 의 자동 계기입니다. 화자 분리 성공과 판 2 요청 A 보관이 모두 있으면 담당 · 기한 요청을 한 번 보관합니다. 조건은
     * 둘 중 늦게 커밋된 쪽의 계기에서 갖춰지고, 한 번만 보관하는 것은 [CaptureMeetingAnalysisRequestHandler.automatic] 의
     * 잠금이 보장합니다.
     */
    fun requestEnrichment(noteId: String): String? {
        val note = notes.findById(noteId) ?: return null
        if (diarizations.jobStatus(noteId)?.outcome != DiarizationOutcome.SUCCEEDED) {
            return decline(noteId, "NOT_DIARIZED", quiet = true)
        }
        val primary = requests.findLatestPrimaryByNoteId(noteId)
        if (primary == null || primary.legacy) return decline(noteId, "NO_SUMMARY_FIRST_REQUEST", quiet = true)
        val requestedBy = requesters.resolve(note) ?: return decline(noteId, NO_REQUESTER)
        val requestId = TSID.Factory.getTsid().toString()
        val captured = captureAs(requestedBy, noteId, requestId, MeetingAnalysisStage.ITEM_ENRICHMENT)
        if (!captured) return decline(noteId, "ALREADY_REQUESTED", quiet = true)
        return requestId
    }

    /**
     * 프로젝트 대비 재요청의 자동 계기입니다. 요청 A 나 앞선 재요청의 RELATIONS 가 실패로 종결된 커밋 뒤에 부릅니다. 다시 요청할지와
     * 상한은 [CaptureMeetingAnalysisRequestHandler.automatic] 이 잠금 안에서 정합니다. 실시간 관계가 실패한 바퀴를 다음 tick 에
     * 다시 하는 것과 같은 자리입니다.
     */
    fun retryRelations(noteId: String): String? {
        val note = notes.findById(noteId) ?: return null
        val requestedBy = requesters.resolve(note) ?: return decline(noteId, NO_REQUESTER)
        val requestId = TSID.Factory.getTsid().toString()
        val captured = captureAs(requestedBy, noteId, requestId, MeetingAnalysisStage.RELATIONS_RETRY)
        if (!captured) return decline(noteId, "RELATIONS_NOT_RETRYABLE")
        return requestId
    }

    /**
     * 해소한 뒤 잠그기 전에 요청자가 떠나면 원본 읽기의 멤버 검사가 거절합니다. 새 요청자를 찾아 다시 접수하지 않고 따로 셉니다.
     * 예외는 계기 쪽이 거절로 남기도록 그대로 던집니다.
     */
    private fun captureAs(
        requestedBy: String,
        noteId: String,
        requestId: String,
        stage: MeetingAnalysisStage,
    ): Boolean = try {
        capture.automatic(requestedBy, noteId, requestId, stage)
    } catch (error: WorkspaceNotFoundException) {
        metrics.requesterLeft()
        throw error
    }

    /** [detail] 은 사유 코드에 딸린 값(결과 종류, 비는 구간의 시작 번호)이다. 코드 문자열에 섞지 않고 따로 싣는다. */
    private fun decline(noteId: String, reason: String, quiet: Boolean = false, detail: Any? = null): String? {
        if (quiet) {
            log.debug("회의 분석 자동 요청 건너뜀: noteId={}, reason={}", noteId, reason)
        } else if (detail == null) {
            log.info("회의 분석 자동 요청 건너뜀: noteId={}, reason={}", noteId, reason)
        } else {
            log.info("회의 분석 자동 요청 건너뜀: noteId={}, reason={}, detail={}", noteId, reason, detail)
        }
        return null
    }

    /** 수동 재요청은 잠금 안에서 흐름을 다시 확인한 뒤 보관한다. */
    fun requestNowRetryable(requestedBy: String, noteId: String): String {
        val requestId = TSID.Factory.getTsid().toString()
        capture.retryable(requestedBy, noteId, requestId)
        return requestId
    }

    private companion object {
        const val NO_REQUESTER = "NO_REQUESTER"
    }
}
