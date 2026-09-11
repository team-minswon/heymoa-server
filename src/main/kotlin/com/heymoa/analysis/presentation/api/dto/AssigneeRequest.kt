package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import io.hypersistence.tsid.TSID
import jakarta.validation.constraints.AssertTrue

/** 사람이 고른 담당. 사람은 `{type: USER|GUEST, id}`, 회의 라벨은 `{type: SPEAKER_LABEL, label}` 이고 노트는 경로가 정한다. */
data class AssigneeRequest(val type: AssigneeType, val id: String? = null, val label: String? = null) {
    @JsonIgnore
    @AssertTrue(message = "사람 담당은 id, 회의 라벨 담당은 label 만 가집니다.")
    fun isShapeValid() = when (type) {
        AssigneeType.USER, AssigneeType.GUEST -> id != null && TSID.isValid(id) && label == null
        AssigneeType.SPEAKER_LABEL -> id == null && !label.isNullOrBlank() && label.length <= MAX_LABEL_LENGTH
    }

    fun toAssignee(noteId: String) = when (type) {
        AssigneeType.SPEAKER_LABEL -> Assignee.speaker(noteId, requireNotNull(label))
        else -> toPerson()
    }

    /** 노트 밖(프로젝트 할 일)에서 받는 담당. 회의 라벨은 요청 DTO 가 먼저 거절한다. */
    fun toPerson() = when (type) {
        AssigneeType.USER -> Assignee.user(requireNotNull(id))
        AssigneeType.GUEST -> Assignee.guest(requireNotNull(id))
        AssigneeType.SPEAKER_LABEL -> error("회의 라벨은 사람 담당이 아닙니다.")
    }

    companion object {
        private const val MAX_LABEL_LENGTH = 8
    }
}
