package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.AssigneeType

/** 사람은 `{type, id, name, image?}`, 한 사람으로 풀리지 않은 회의 라벨은 `{type, noteId, label}` 입니다. 사진이 없으면 `image` 키가 없습니다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class AssigneeResponse(
    val type: AssigneeType,
    val id: String? = null,
    val name: String? = null,
    val image: String? = null,
    val noteId: String? = null,
    val label: String? = null,
) {
    companion object {
        fun from(resolved: ResolvedAssignee) = when (resolved) {
            is ResolvedAssignee.Person ->
                AssigneeResponse(resolved.type, id = resolved.id, name = resolved.name, image = resolved.image)

            is ResolvedAssignee.SpeakerLabel ->
                AssigneeResponse(AssigneeType.SPEAKER_LABEL, noteId = resolved.noteId, label = resolved.label)
        }
    }
}
