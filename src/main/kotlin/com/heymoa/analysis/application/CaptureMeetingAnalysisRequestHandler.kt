package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import com.heymoa.analysis.infra.ai.MeetingAnalysisPayloadFactory
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 회의 분석 요청을 보관합니다. 같은 요청 ID 는 보관 본문으로 수렴합니다. 요청은 매번 모든 영역이고 이전 실행을 재사용하지 않습니다.
 * JSON 의 모양은 infra Factory 만 압니다.
 */
@Component
class CaptureMeetingAnalysisRequestHandler(
    private val reader: ReadMeetingAnalysisSourceHandler,
    private val access: NoteAccessHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val payloads: MeetingAnalysisPayloadFactory,
    private val lifecycle: MeetingAnalysisLifecycleLog,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(userId: String, noteId: String, requestId: String): String {
        access.requireNoteMember(userId, noteId)
        requests.findById(requestId)?.let { stored ->
            if (stored.noteId != noteId || stored.requestedBy != userId) {
                throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.STORED_REQUEST_MISMATCH)
            }
            return stored.requestBody
        }
        val body = payloads.create(requestId, reader(userId, noteId), userId)
        requests.save(MeetingAnalysisRequest.create(requestId, noteId, userId, body))
        lifecycle.captured(requestId, noteId)
        return body
    }
}
