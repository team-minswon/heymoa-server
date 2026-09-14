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
 * 형식 규칙은 validator 애노테이션이고, 깨지면 그 필드 경로가 거절 로그에 남는다.
 * 성공 결과 본문([result])의 모양은 목적별 결과 DTO 가 본다.
 */
data class ProjectAnalysisReceiptPayload(
    @field:Tsid val requestId: String,
    @field:Tsid val runId: String,
    @field:Tsid val projectId: String,
    @param:JsonProperty(required = true) @field:Tsid val noteId: String?,
    @field:NotBlank val inputVersion: String,
    val purpose: ProjectAnalysisPurpose,
    val status: ProjectAnalysisRunStatus,
    val outcome: ProjectAnalysisOutcome,
    @param:JsonProperty(required = true) @field:Tsid val resultVersion: String?,
    val result: JsonNode? = null,
    @param:JsonProperty(required = true) @field:Valid val error: Error?,
) {
    /** 명시 null 과 생략을 같이 본다. 실패 callback 은 `result: null` 을 보낸다. */
    fun resultNode(): JsonNode? = result?.takeUnless { it.isNull }

    @JsonIgnore
    @AssertTrue
    fun isNoteAbsent() = noteId == null

    @JsonIgnore
    @AssertTrue
    fun isPendingBare() = outcome != ProjectAnalysisOutcome.PENDING ||
        (resultVersion == null && resultNode() == null && error == null)

    @JsonIgnore
    @AssertTrue
    fun isOutcomeTerminal() = outcome == ProjectAnalysisOutcome.PENDING || status == ProjectAnalysisRunStatus.TERMINAL

    @JsonIgnore
    @AssertTrue
    fun isTerminalSettled() = status != ProjectAnalysisRunStatus.TERMINAL || outcome != ProjectAnalysisOutcome.PENDING

    @JsonIgnore
    @AssertTrue
    fun isSucceededVersioned() = outcome != ProjectAnalysisOutcome.SUCCEEDED || resultVersion != null

    @JsonIgnore
    @AssertTrue
    fun isSucceededErrorFree() = outcome != ProjectAnalysisOutcome.SUCCEEDED || error == null

    @JsonIgnore
    @AssertTrue
    fun isFailedUnversioned() = outcome != ProjectAnalysisOutcome.FAILED || resultVersion == null

    @JsonIgnore
    @AssertTrue
    fun isFailedWithError() = outcome != ProjectAnalysisOutcome.FAILED || error != null

    @JsonIgnore
    @AssertTrue
    fun isResultOnlyOnSuccess() = outcome == ProjectAnalysisOutcome.SUCCEEDED || resultNode() == null

    fun execution() = ProjectAnalysisExecution(requestId, runId, projectId, inputVersion, purpose)

    data class Error(@field:NotBlank val code: String, @field:NotBlank val message: String)
}
