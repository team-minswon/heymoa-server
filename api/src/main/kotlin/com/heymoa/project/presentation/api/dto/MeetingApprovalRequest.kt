package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.heymoa.common.presentation.api.validation.Tsid
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min

/** 회의 확정 요청. 확정할 검토본과 그 판을 보낸다. 끝낼 옛 노드는 검토에서 저장한 선택이 정한다. */
data class MeetingApprovalRequest(
    // 그대로 `meeting_approvals.id`(VARCHAR(13)) 가 된다. 조회가 막아 주지 않는 자리다.
    @field:Tsid val requestId: String,
    val reviewId: String,
    @field:Min(1) val reviewRevision: Long,
    @param:JsonSetter(nulls = Nulls.FAIL)
    @field:AssertTrue(message = "승인 방식이 변경되었습니다. 화면을 새로고침한 뒤 다시 확인해 주세요.")
    val projectSelectionConfirmed: Boolean = false,
) {
    fun toCommand(requestedBy: String, noteId: String, body: String) =
        ApproveMeetingReviewCommand(requestedBy, noteId, requestId, reviewId, reviewRevision, body)
}
