package com.heymoa.analysis.application

import com.heymoa.note.application.NoteRepository
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 회의 시작자로 회의 분석 요청 행을 보관하고 heymoa-ai 로 보냅니다. 화자 분리 완료·회의 종료의 커밋 뒤 계기와 재요청이 부릅니다.
 *
 * 구형 분석 결과가 있는 노트는 새 흐름 대상이 아니고, 최신 요청이 아직 종결 전이면 새 요청을 만들지 않습니다(순차).
 * 전송이 실패하면 요청 행이 runId 없이 남아 흐름 상태가 분석 실패로 보이고, 회의 시작자가 재요청합니다. 스위퍼는 없습니다.
 */
@Component
class RequestMeetingAnalysisHandler(
    private val notes: NoteRepository,
    private val legacy: AnalysisJobQueryDao,
    private val requests: MeetingAnalysisRequestRepository,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val dispatch: DispatchMeetingAnalysisRequestHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 요청 행을 만들었으면 그 ID, 대상이 아니거나 이미 진행 중이면 null 입니다. */
    fun request(noteId: String): String? {
        val requestedBy = notes.findById(noteId)?.meetingStartedById ?: return null
        if (legacy.findLatestResultByNoteId(noteId) != null) return null
        // ponytail: 잠금 없이 최신 요청을 본다. 두 계기가 같은 순간에 오면 요청이 둘 생길 수 있고, 최신 것만 흐름 상태가 읽는다.
        val latest = requests.findLatestByNoteId(noteId)
        if (latest != null && latest.callbackBody == null) return null
        val requestId = TSID.Factory.getTsid().toString()
        capture(requestedBy, noteId, requestId)
        try {
            dispatch(requestId)
        } catch (error: RuntimeException) {
            log.warn("회의 분석 전송 실패: noteId={}, requestId={}, reason={}", noteId, requestId, error.javaClass.simpleName)
        }
        return requestId
    }
}
