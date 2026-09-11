package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingReferenceType
import org.springframework.stereotype.Component

/** 보관한 요청 본문에서 콜백을 대조할 범위(영역·명제 참조·발화)만 읽습니다. */
@Component
class MeetingAnalysisRequestReader(mapper: ObjectMapper) {
    private val reader = mapper.heymoaAiReader(Request::class.java)

    fun read(body: String): MeetingAnalysisInputScope = try {
        val request = reader.readValue<Request>(body)
        val input = request.inputs
        MeetingAnalysisInputScope(
            request.requestId,
            input.noteId,
            input.projectId,
            request.requestedRegions,
            input.proposals.map {
                MeetingAnalysisReference(MeetingReferenceType.ORIGINAL, it.reference.proposalId, it.reference.revision)
            }.toSet(),
            input.utterances.map { it.id }.toSet(),
        )
    } catch (_: JsonProcessingException) {
        throw MeetingAnalysisResultInvalidException(MeetingAnalysisRejectReason.FORMAT_INVALID)
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Request(
        val requestId: String,
        val requestedRegions: List<MeetingAnalysisRegion>,
        val inputs: Inputs,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Inputs(
        val noteId: String,
        val projectId: String,
        val proposals: List<Proposal>,
        val utterances: List<Utterance>,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Proposal(val reference: Reference)

    private data class Reference(val proposalId: String, val revision: Long)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Utterance(val id: String)
}
