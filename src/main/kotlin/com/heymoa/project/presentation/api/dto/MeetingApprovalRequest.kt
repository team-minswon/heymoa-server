package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import io.hypersistence.tsid.TSID
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min

/**
 * 회의 확정 요청. 확정할 검토본 판과, 분석의 대체 제안에서 사람이 받은 옛 노드(종료할 노드)를 보낸다.
 * 식별자 목록은 `List<@Tsid String>` 이 validator 에 안 걸려 `@AssertTrue` 로 원소를 직접 본다.
 */
data class MeetingApprovalRequest(
    @field:Tsid val requestId: String,
    @field:Tsid val reviewId: String,
    @field:Min(1) val reviewRevision: Long,
    val endNodeIds: List<String>,
) {
    @JsonIgnore
    @AssertTrue(message = "종료할 노드 ID 형식이 아닙니다.")
    @Suppress("SENSELESS_COMPARISON")
    fun isEndNodeIdsTsid() = endNodeIds.all { it != null && TSID.isValid(it) }

    @JsonIgnore
    @AssertTrue(message = "같은 노드를 두 번 끝낼 수 없습니다.")
    fun isEndNodeIdsDistinct() = endNodeIds.distinct().size == endNodeIds.size

    fun toCommand(requestedBy: String, noteId: String, body: String) =
        ApproveMeetingReviewCommand(requestedBy, noteId, requestId, reviewId, reviewRevision, endNodeIds, body)
}
