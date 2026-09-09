package com.heymoa.proposal.presentation.api.dto

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.common.domain.InvalidTsidException
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.proposal.domain.operation.ProposalOperations
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

/** 연산마다 쓰는 필드가 다르다. 필수 필드 조합은 각 도메인 연산이 검사합니다. */
data class ProposalDeltaRequest(
    val operation: String,
    val targetProposalId: String? = null,
    @field:Min(1) val expectedTargetRevision: Long? = null,
    val resultKind: ProposalKind? = null,
    val content: String? = null,
    @field:Valid val results: List<ProposalResultRequest> = emptyList(),
    @field:Valid val citations: List<ProposalCitationRequest> = emptyList(),
    val metadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
    val proposalMetadata: ObjectNode = JsonNodeFactory.instance.objectNode(),
) {
    init {
        if (targetProposalId != null && !TSID.isValid(targetProposalId)) throw InvalidTsidException()
    }

    fun toDelta(): ProposalDelta = ProposalDelta(
        operation = ProposalOperations.byName(operation)
            ?: throw TranscriptAnalysisApplyInvalidException(TranscriptAnalysisRejectReason.OPERATION_UNKNOWN),
        target = target(),
        kind = resultKind,
        content = content,
        results = results.map(ProposalResultRequest::toDraft),
        citations = citations.map(ProposalCitationRequest::toCitation),
        metadata = metadata.toString(),
        proposalMetadata = proposalMetadata.toString(),
    )

    private fun target(): ProposalKey? = when {
        targetProposalId == null && expectedTargetRevision == null -> null

        targetProposalId != null && expectedTargetRevision != null -> ProposalKey(
            targetProposalId,
            expectedTargetRevision,
        )

        else -> throw TranscriptAnalysisApplyInvalidException(TranscriptAnalysisRejectReason.DELTA_FIELDS_INVALID)
    }
}
