package com.heymoa.project.application.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisOutcome
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRunStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import tools.jackson.databind.JsonNode

/**
 * 프로젝트 분석 실행 영수증의 전송 형태. 종결 callback 과 보관한 callback 원문이 같은 모양이라 한 벌만 둔다.
 * 형식 규칙은 validator 애노테이션이고, 깨지면 그 필드 경로가 거절 로그에 남는다.
 * 성공 결과 본문([result])의 모양은 목적별 결과 DTO 가 본다.
 *
 * `requestId` 와 `noteId` 는 옛 heymoa-ai 가 싣던 칸이라 받기만 하고 읽지 않습니다. 요청 ID 는 경로가 정본이고 노트는 늘
 * 없습니다. 모르는 칸을 거절하는 읽기이므로 이 둘만 이름으로 지정해 버립니다.
 */
@JsonIgnoreProperties("requestId", "noteId")
data class ProjectAnalysisReceiptPayload(
    val runId: String,
    val projectId: String,
    @field:NotBlank val inputVersion: String,
    val purpose: ProjectAnalysisPurpose,
    val status: ProjectAnalysisRunStatus,
    val outcome: ProjectAnalysisOutcome,
    @param:JsonProperty(required = true) val resultVersion: String?,
    val result: JsonNode? = null,
    @param:JsonProperty(required = true) @field:Valid val error: Error?,
) {
    /** 명시 null 과 생략을 같이 본다. 실패 callback 은 `result: null` 을 보낸다. */
    fun resultNode(): JsonNode? = result?.takeUnless { it.isNull }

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

    fun execution(requestId: String) = ProjectAnalysisExecution(requestId, runId, projectId, inputVersion, purpose)

    data class Error(@field:NotBlank val code: String, @field:NotBlank val message: String)
}
