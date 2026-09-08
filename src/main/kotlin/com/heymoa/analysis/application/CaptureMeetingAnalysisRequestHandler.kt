package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.MeetingAnalysisPayloadFactory
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class CaptureMeetingAnalysisRequestHandler(
    private val reader: ReadMeetingAnalysisSourceHandler,
    private val access: NoteAccessHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val payloads: MeetingAnalysisPayloadFactory,
    private val mapper: ObjectMapper,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(userId: String, noteId: String, requestId: String): String {
        access.requireNoteMember(userId, noteId)
        requests.findById(requestId)?.let {
            if (it.noteId != noteId || it.requestedBy != userId) throw MeetingAnalysisRequestConflictException()
            return it.requestBody
        }
        val source = reader(userId, noteId)
        val body = payloads.create(requestId, source)
        requests.save(MeetingAnalysisRequest.create(requestId, noteId, userId, mapper.writeValueAsString(source), body))
        return body
    }
}
