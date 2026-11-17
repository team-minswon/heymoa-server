package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.heymoa.analysis.application.MeetingAnalysisRequestReadPort
import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.ai.heymoaAiReader
import com.heymoa.shared.infra.ai.storedAiResult
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

@Component
class MeetingAnalysisRequestReader(mapper: JsonMapper) : MeetingAnalysisRequestReadPort {
    private val reader = mapper.heymoaAiReader(Request::class.java)

    override fun read(body: String): MeetingAnalysisInputScope {
        val request = storedAiResult { reader.readValue<Request>(body) }
        val input = request.inputs
        return MeetingAnalysisInputScope(
            request.requestId,
            request.schemaVersion,
            input.noteId,
            input.projectId,
            request.requestedRegions,
            input.proposals.map { it.reference.toReference() }.toSet(),
            input.utterances.map { it.id }.toSet(),
            input.speakers.map { it.id }.toSet(),
            input.participants.map { Assignee(it.type, it.id) }.toSet(),
            input.proposals.filter { it.kind == ProposalKind.ACTION_ITEM }.map { it.reference.toReference() }.toSet(),
        )
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Request(
        val requestId: String,
        val schemaVersion: Int? = null,
        val requestedRegions: List<MeetingAnalysisRegion>,
        val inputs: Inputs,
    )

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
        fun toReference() = MeetingAnalysisReference(proposalId, revision)
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Utterance(val id: String)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Speaker(val id: String)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Participant(val type: AssigneeType, val id: String)
}
