package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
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
    private val reviews: MeetingReviewRepository,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        userId: String,
        noteId: String,
        requestId: String,
        expectedReviewVersion: Long? = null,
    ): String {
        access.requireNoteMember(userId, noteId)
        requests.findById(requestId)?.let {
            if (it.noteId != noteId || it.requestedBy != userId) throw MeetingAnalysisRequestConflictException()
            val stored = mapper.readTree(it.requestBody).path("inputs").path("reviewSnapshot").path("revision")
            val storedVersion = if (stored.isMissingNode) null else stored.longValue()
            if (storedVersion != expectedReviewVersion) throw MeetingAnalysisRequestConflictException()
            return it.requestBody
        }
        val source = reader(userId, noteId)
        val review = expectedReviewVersion?.let { expected ->
            val current = reviews.findByNoteId(noteId) ?: throw MeetingReviewNotFoundException()
            current.requireVersion(expected)
            val originals = source.contents.proposals.associateBy { it.proposalId }
            current.items.forEach { item ->
                item.originalProposalRef?.let { original ->
                    val head = originals[original.proposalId]
                    if (head?.revision != original.revision ||
                        (item.included && head.closeReason == com.heymoa.proposal.domain.ProposalCloseReason.RETRACTED)
                    ) {
                        throw MeetingReviewConflictException()
                    }
                }
            }
            MeetingReviewSnapshot.of(current)
        }
        val body = payloads.create(requestId, source, review)
        requests.save(MeetingAnalysisRequest.create(requestId, noteId, userId, mapper.writeValueAsString(source), body))
        return body
    }
}
