package com.heymoa.project.infra.ai

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.AssigneeType

/** 개념 요약 입력의 할 일 담당. 사람은 `{type, id, name}`, 풀리지 않은 회의 라벨은 `{type, noteId, label}` 이다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class ProjectAssigneeBody(
    val type: AssigneeType,
    val id: String? = null,
    val name: String? = null,
    val noteId: String? = null,
    val label: String? = null,
) {
    fun toResolved(): ResolvedAssignee = when (type) {
        AssigneeType.SPEAKER_LABEL -> ResolvedAssignee.SpeakerLabel(requireNotNull(noteId), requireNotNull(label))
        else -> ResolvedAssignee.Person(type, requireNotNull(id), requireNotNull(name))
    }

    companion object {
        fun from(resolved: ResolvedAssignee) = when (resolved) {
            is ResolvedAssignee.Person -> ProjectAssigneeBody(resolved.type, id = resolved.id, name = resolved.name)

            is ResolvedAssignee.SpeakerLabel ->
                ProjectAssigneeBody(AssigneeType.SPEAKER_LABEL, noteId = resolved.noteId, label = resolved.label)
        }
    }
}
