package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.MeetingAnalysisPayloadFactory
import com.heymoa.common.domain.reject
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
    private val previousResults: MeetingAnalysisPreviousResultHandler,
    private val responses: com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        userId: String,
        noteId: String,
        requestId: String,
        expectedReviewVersion: Long? = null,
        previousRequestId: String? = null,
        requestedRegions: List<String> = listOf("RELATIONS", "EVALUATION"),
    ): String {
        access.requireNoteMember(userId, noteId)
        val regions = listOf("RELATIONS", "EVALUATION").filter { it in requestedRegions }
        if (regions.isEmpty() || regions.size != requestedRegions.size ||
            (previousRequestId == null && regions.size != 2)
        ) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.REGIONS_INVALID)
        }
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
        requests.findById(requestId)?.let {
            if (it.noteId != noteId || it.requestedBy != userId) {
                throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.STORED_REQUEST_MISMATCH)
            }
            val storedBody = mapper.readTree(it.requestBody)
            if (storedBody.path("previousRunId").textValue() != previous?.runId ||
                storedBody.path("requestedRegions") != mapper.valueToTree<JsonNode>(regions)
            ) {
                throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.STORED_REQUEST_MISMATCH)
            }
            val stored = storedBody.path("inputs").path("reviewSnapshot").path("revision")
            val storedVersion = if (stored.isMissingNode) null else stored.longValue()
            if (storedVersion != expectedReviewVersion) {
                throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.STORED_REVIEW_VERSION)
            }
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
        val tree = mapper.readTree(
            payloads.create(requestId, source, review),
        ) as com.fasterxml.jackson.databind.node.ObjectNode
        val sourceBody = mapper.writeValueAsString(source)
        if (previous != null) {
            if (mapper.readTree(previous.sourceSnapshot) != mapper.readTree(sourceBody) ||
                mapper.readTree(previous.requestBody)["inputs"] != tree["inputs"]
            ) {
                throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.SOURCE_CHANGED)
            }
            previousResults.retained(
                responses.readStored(requireNotNull(previous.callbackBody)),
                regions.map { com.heymoa.analysis.domain.MeetingAnalysisRegion.valueOf(it) },
            )
            tree.put("previousRunId", previous.runId)
        }
        tree.set<JsonNode>("requestedRegions", mapper.valueToTree(regions))
        val body = mapper.writeValueAsString(tree)
        requests.save(MeetingAnalysisRequest.create(requestId, noteId, userId, sourceBody, body))
        return body
    }
}
