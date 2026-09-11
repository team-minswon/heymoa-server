package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingReferenceType
import com.heymoa.proposal.domain.ProposalKind
import org.springframework.stereotype.Component

/** 보관한 요청 본문에서 콜백을 대조할 범위(영역·명제 참조·발화·화자·참여자)만 읽습니다. */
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
            input.proposals.map { it.reference.toReference() }.toSet(),
            input.utterances.map { it.id }.toSet(),
            input.speakers.map { it.id }.toSet(),
            input.participants.map { Assignee(it.type, it.id) }.toSet(),
            input.proposals.filter { it.kind == ProposalKind.ACTION_ITEM }.map { it.reference.toReference() }.toSet(),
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

    /** `speakers`·`participants` 가 없는 요청(2-7a 이전 보관 본문)은 빈 목록으로 읽는다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Inputs(
        val noteId: String,
        val projectId: String,
        val proposals: List<Proposal>,
        val utterances: List<Utterance>,
        val speakers: List<Speaker> = emptyList(),
        val participants: List<Participant> = emptyList(),
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Proposal(val reference: Reference, val kind: ProposalKind)

    private data class Reference(val proposalId: String, val revision: Long) {
        fun toReference() = MeetingAnalysisReference(MeetingReferenceType.ORIGINAL, proposalId, revision)
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Utterance(val id: String)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Speaker(val id: String)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Participant(val type: AssigneeType, val id: String)
}
