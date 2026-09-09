package com.heymoa.project.infra.ai.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisOutcome
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRunStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank

/**
 * 프로젝트 분석 실행 영수증의 전송 형태. AI 접수 응답, 종결 callback, 보관한 callback 원문이 같은 모양이라 한 벌만 둔다.
 * 형식 규칙은 validator 애노테이션이고 메시지가 [com.heymoa.project.domain.ProjectAnalysisRejectReason] 코드다.
 * 성공 결과 본문([result])의 모양은 목적별 결과 DTO 가 본다.
 */
data class ProjectAnalysisReceiptPayload(
    @field:Tsid(message = "IDENTIFIER_INVALID") val requestId: String,
    @field:Tsid(message = "IDENTIFIER_INVALID") val runId: String,
    @field:Tsid(message = "IDENTIFIER_INVALID") val projectId: String,
    @param:JsonProperty(required = true) @field:Tsid(message = "IDENTIFIER_INVALID") val noteId: String?,
    @field:NotBlank(message = "INPUT_VERSION_BLANK") val inputVersion: String,
    @param:JsonProperty(required = true) @field:Tsid(message = "PREVIOUS_RUN_INVALID") val previousRunId: String?,
    val purpose: ProjectAnalysisPurpose,
    val status: ProjectAnalysisRunStatus,
    val outcome: ProjectAnalysisOutcome,
    @param:JsonProperty(required = true) @field:Tsid(message = "RESULT_VERSION_INVALID") val resultVersion: String?,
    val result: JsonNode? = null,
    @param:JsonProperty(required = true) @field:Valid val error: Error?,
) {
    /** 명시 null 과 생략을 같이 본다. 실패 callback 은 `result: null` 을 보낸다. */
    fun resultNode(): JsonNode? = result?.takeUnless { it.isNull }

    @JsonIgnore
    @AssertTrue(message = "NOTE_PURPOSE_MISMATCH")
    fun isNoteMatchingPurpose() = (purpose == ProjectAnalysisPurpose.COMPARISON) == (noteId != null)

    @JsonIgnore
    @AssertTrue(message = "PENDING_WITH_PAYLOAD")
    fun isPendingBare() = outcome != ProjectAnalysisOutcome.PENDING ||
        (resultVersion == null && resultNode() == null && error == null)

    @JsonIgnore
    @AssertTrue(message = "OUTCOME_BEFORE_TERMINAL")
    fun isOutcomeTerminal() = outcome == ProjectAnalysisOutcome.PENDING || status == ProjectAnalysisRunStatus.TERMINAL

    @JsonIgnore
    @AssertTrue(message = "TERMINAL_WITH_PENDING")
    fun isTerminalSettled() = status != ProjectAnalysisRunStatus.TERMINAL || outcome != ProjectAnalysisOutcome.PENDING

    @JsonIgnore
    @AssertTrue(message = "SUCCEEDED_WITHOUT_VERSION")
    fun isSucceededVersioned() = outcome != ProjectAnalysisOutcome.SUCCEEDED || resultVersion != null

    @JsonIgnore
    @AssertTrue(message = "SUCCEEDED_WITH_ERROR")
    fun isSucceededErrorFree() = outcome != ProjectAnalysisOutcome.SUCCEEDED || error == null

    @JsonIgnore
    @AssertTrue(message = "FAILED_WITH_VERSION")
    fun isFailedUnversioned() = outcome != ProjectAnalysisOutcome.FAILED || resultVersion == null

    @JsonIgnore
    @AssertTrue(message = "FAILED_WITHOUT_ERROR")
    fun isFailedWithError() = outcome != ProjectAnalysisOutcome.FAILED || error != null

    @JsonIgnore
    @AssertTrue(message = "RESULT_ON_NON_SUCCESS")
    fun isResultOnlyOnSuccess() = outcome == ProjectAnalysisOutcome.SUCCEEDED || resultNode() == null

    fun execution() =
        ProjectAnalysisExecution(requestId, runId, projectId, inputVersion, purpose, noteId, previousRunId)

    data class Error(
        @field:NotBlank(message = "ERROR_CODE_BLANK") val code: String,
        @field:NotBlank(message = "ERROR_MESSAGE_BLANK") val message: String,
    )
}
