package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.domain.MeetingRelationJudgment
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

data class MeetingRelationsResultRequest(
    @field:Valid val contexts: List<Context>,
    @field:Valid val relations: List<Relation>,
) {
    fun toResult() = MeetingRelationsResult(contexts.map { it.toContext() }, relations.map { it.toRelation() })

    data class Context(
        @field:Valid val proposal: MeetingAnalysisReferenceRequest,
        @field:NotBlank(message = "EXPLANATION_BLANK") val explanation: String,
        val citations: List<String>,
        val judgment: MeetingRelationJudgment,
    ) {
        /**
         * `List<@Tsid String>` 은 코틀린이 타입 인자 애노테이션을 바이트코드에 안 남겨 validator 가 안 문다
         * (`AgentChatRequests` 참고). null 원소도 여기서 잡는다 — Jackson 코틀린 모듈은 `[null]` 을 통과시킨다.
         */
        @JsonIgnore
        @AssertTrue(message = "CITATION_ID_INVALID")
        @Suppress("SENSELESS_COMPARISON")
        fun isCitationsTsid() = citations.all { it != null && TSID.isValid(it) }

        @JsonIgnore
        @AssertTrue(message = "CITATION_DUPLICATED")
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        @JsonIgnore
        @AssertTrue(message = "PROPOSED_WITHOUT_CITATION")
        fun isProposedCited() = judgment != MeetingRelationJudgment.PROPOSED || citations.isNotEmpty()

        fun toContext() = MeetingRelationsResult.Context(proposal.toReference(), explanation, citations, judgment)
    }

    data class Relation(
        @field:Valid val source: MeetingAnalysisReferenceRequest,
        @field:Valid val target: MeetingAnalysisReferenceRequest,
        @field:NotBlank(message = "KIND_BLANK") val kind: String,
        @field:NotBlank(message = "LABEL_BLANK") val label: String,
        @field:Min(1, message = "DEFINITION_VERSION_INVALID") val definitionVersion: Long,
        @field:NotBlank(message = "REASON_BLANK") val reason: String,
        val judgment: MeetingRelationJudgment,
        val citations: List<String>,
    ) {
        @JsonIgnore
        @AssertTrue(message = "SELF_RELATION")
        fun isNotSelfRelation() = source.id == null || source.id != target.id

        @JsonIgnore
        @AssertTrue(message = "ENDPOINT_TYPE_MISMATCH")
        fun isSameEndpointType() = source.original == target.original

        /**
         * `List<@Tsid String>` 은 코틀린이 타입 인자 애노테이션을 바이트코드에 안 남겨 validator 가 안 문다
         * (`AgentChatRequests` 참고). null 원소도 여기서 잡는다 — Jackson 코틀린 모듈은 `[null]` 을 통과시킨다.
         */
        @JsonIgnore
        @AssertTrue(message = "CITATION_ID_INVALID")
        @Suppress("SENSELESS_COMPARISON")
        fun isCitationsTsid() = citations.all { it != null && TSID.isValid(it) }

        @JsonIgnore
        @AssertTrue(message = "CITATION_DUPLICATED")
        fun isCitationsDistinct() = citations.distinct().size == citations.size

        @JsonIgnore
        @AssertTrue(message = "PROPOSED_WITHOUT_CITATION")
        fun isProposedCited() = judgment != MeetingRelationJudgment.PROPOSED || citations.isNotEmpty()

        fun toRelation() = MeetingRelationsResult.Relation(
            source.toReference(),
            target.toReference(),
            kind,
            label,
            definitionVersion,
            reason,
            judgment,
            citations,
        )
    }
}
