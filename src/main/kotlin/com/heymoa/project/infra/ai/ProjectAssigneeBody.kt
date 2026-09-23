package com.heymoa.project.infra.ai

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.AssigneeType

/**
 * 개념 요약 입력의 할 일 담당. 사람은 `{type, id, name}`, 풀리지 않은 회의 라벨은 `{type, noteId, label}` 이다.
 *
 * **`image` 를 싣지 않는다.** `AssigneeResponse` 와 쌍둥이라 같이 고치는 것이 일관적으로 보이지만,
 * 이쪽은 heymoa-ai 로 **나가는** 본문이고 ai 의 입력 모델이 모르는 키를 거절한다. 그리고 담당의
 * 사진은 프롬프트가 읽을 것이 아니다.
 */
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

        // 사진은 보낸 적이 없으니 돌려받을 것도 없다. 이 경로는 우리가 쓴 본문을 되읽어 callback
        // 출처를 대조하는 자리이고 화면으로 가지 않는다.
        else -> ResolvedAssignee.Person(type, requireNotNull(id), requireNotNull(name), image = null)
    }

    companion object {
        fun from(resolved: ResolvedAssignee) = when (resolved) {
            is ResolvedAssignee.Person -> ProjectAssigneeBody(resolved.type, id = resolved.id, name = resolved.name)

            is ResolvedAssignee.SpeakerLabel ->
                ProjectAssigneeBody(AssigneeType.SPEAKER_LABEL, noteId = resolved.noteId, label = resolved.label)
        }
    }
}
