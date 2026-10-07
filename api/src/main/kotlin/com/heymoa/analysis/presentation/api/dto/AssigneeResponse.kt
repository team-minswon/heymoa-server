package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.AssigneeType

/**
 * 조회 시점 담당. 사람은 `{type, id, name, image?}`, 한 사람으로 풀리지 않은 회의 라벨은
 * `{type, noteId, label}` 만 싣는다.
 *
 * `image` 는 계정에 사진이 없거나 담당이 임시 참여자면 빠진다 — `NON_NULL` 이라 키 자체가 없다.
 */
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
