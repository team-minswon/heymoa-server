package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import com.heymoa.analysis.infra.ai.MeetingAnalysisPayloadFactory
import com.heymoa.analysis.infra.ai.MeetingAnalysisRequestReader
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.common.domain.reject
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.proposal.domain.ProposalCloseReason
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 회의 분석 요청을 보관합니다. 같은 요청 ID 는 보관 본문으로 수렴하고, 부분 재생성은 이전 요청의 원본이 그대로일 때만 받습니다.
 * JSON 의 모양은 infra Reader·Factory 만 알고 여기는 보관 사실만 대조합니다.
 */
@Component
class CaptureMeetingAnalysisRequestHandler(
    private val reader: ReadMeetingAnalysisSourceHandler,
    private val access: NoteAccessHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val payloads: MeetingAnalysisPayloadFactory,
    private val bodies: MeetingAnalysisRequestReader,
    private val reviews: MeetingReviewRepository,
    private val previousResults: MeetingAnalysisPreviousResultHandler,
    private val responses: MeetingAnalysisResponseReader,
    private val lifecycle: MeetingAnalysisLifecycleLog,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        userId: String,
        noteId: String,
        requestId: String,
        expectedReviewVersion: Long? = null,
        previousRequestId: String? = null,
        requestedRegions: List<MeetingAnalysisRegion> = MeetingAnalysisRegion.entries,
    ): String {
        access.requireNoteMember(userId, noteId)
        reject(
            MeetingAnalysisConflictReason.REGIONS_INVALID to (
                requestedRegions.isEmpty() || requestedRegions.distinct().size != requestedRegions.size ||
                    (previousRequestId == null && requestedRegions.size != MeetingAnalysisRegion.entries.size)
                ),
        ) { MeetingAnalysisRequestConflictException(it) }
        val previous = previousRequestId?.let { id ->
            val stored = requests.findById(id)
                ?: throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.PREVIOUS_REQUEST_UNKNOWN)
            reject(
                MeetingAnalysisConflictReason.PREVIOUS_REQUEST_MISMATCH to
                    (stored.noteId != noteId || stored.requestedBy != userId),
                MeetingAnalysisConflictReason.PREVIOUS_CALLBACK_MISSING to (stored.callbackBody == null),
            ) { MeetingAnalysisRequestConflictException(it) }
            stored
        }
        requests.findById(requestId)?.let { stored ->
            val scope = bodies.read(stored.requestBody)
            reject(
                MeetingAnalysisConflictReason.STORED_REQUEST_MISMATCH to (
                    stored.noteId != noteId || stored.requestedBy != userId ||
                        scope.previousRunId != previous?.runId || scope.requestedRegions != requestedRegions
                    ),
                MeetingAnalysisConflictReason.STORED_REVIEW_VERSION to (scope.reviewRevision != expectedReviewVersion),
            ) { MeetingAnalysisRequestConflictException(it) }
            return stored.requestBody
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
                        (item.included && head.closeReason == ProposalCloseReason.RETRACTED)
                    ) {
                        throw MeetingReviewConflictException()
                    }
                }
            }
            MeetingReviewSnapshot.of(current)
        }
        val body = payloads.create(requestId, source, review, requestedRegions, previous?.runId)
        if (previous != null) {
            reject(
                MeetingAnalysisConflictReason.SOURCE_CHANGED to (
                    !payloads.sameSource(previous.sourceSnapshot, source) ||
                        !bodies.sameInputs(previous.requestBody, body)
                    ),
            ) { MeetingAnalysisRequestConflictException(it) }
            previousResults.retained(responses.readStored(requireNotNull(previous.callbackBody)), requestedRegions)
        }
        requests.save(MeetingAnalysisRequest.create(requestId, noteId, userId, payloads.sourceSnapshot(source), body))
        lifecycle.captured(requestId, noteId, requestedRegions.size, previous?.runId)
        return body
    }
}
