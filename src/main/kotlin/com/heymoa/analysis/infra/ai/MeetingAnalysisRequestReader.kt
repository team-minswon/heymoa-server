package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisReference
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingReferenceType
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisRequestReader(mapper: ObjectMapper) {
    private val reader = mapper.meetingAnalysisReader(Request::class.java)

    fun read(body: String): MeetingAnalysisInputScope = try {
        val request = reader.readValue<Request>(body)
        val input = request.inputs
        val refs = input.reviewSnapshot?.items?.filter { it.included }?.map { it.reference }
            ?: input.proposals.map { it.reference }
        MeetingAnalysisInputScope(
            request.requestId,
            input.noteId,
            input.projectId,
            request.previousRunId,
            request.requestedRegions,
            refs.map { it.toReference() }.toSet(),
            input.utterances.map { it.id }.toSet(),
        )
    } catch (_: JsonProcessingException) {
        throw MeetingAnalysisResultInvalidException(MeetingAnalysisRejectReason.FORMAT_INVALID)
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Request(
        val requestId: String,
        val previousRunId: String? = null,
        val requestedRegions: List<MeetingAnalysisRegion>,
        val inputs: Inputs,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Inputs(
        val noteId: String,
        val projectId: String,
        val proposals: List<Proposal>,
        val utterances: List<Utterance>,
        val reviewSnapshot: Review? = null,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Proposal(val reference: Reference)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Utterance(val id: String)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Review(val items: List<Item>)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Item(val included: Boolean, val reference: Reference)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Reference(
        val revision: Long,
        val proposalId: String? = null,
        val type: String? = null,
        val itemId: String? = null,
    ) {
        fun toReference(): MeetingAnalysisReference = when {
            type == null && itemId == null && proposalId != null ->
                MeetingAnalysisReference(MeetingReferenceType.ORIGINAL, proposalId, revision)

            type == MeetingReferenceType.REVIEW.name && proposalId == null && itemId != null ->
                MeetingAnalysisReference(MeetingReferenceType.REVIEW, itemId, revision)

            else -> throw MeetingAnalysisResultInvalidException(MeetingAnalysisRejectReason.REFERENCE_SHAPE_INVALID)
        }
    }
}
