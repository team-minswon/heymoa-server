package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.Assignee

/** AI 결과의 담당 참조. 말한 사람은 요청 `speakers` 의 화자 id, 말하지 않은 참여자는 계정·임시 참여자다. */
sealed interface MeetingAssigneeReference {
    /** 검토 항목에 저장할 담당. 라벨 화자 id 가 아니면 담당으로 옮기지 않는다. */
    fun toAssignee(noteId: String): Assignee?

    data class Speaker(val speakerId: String) : MeetingAssigneeReference {
        override fun toAssignee(noteId: String) = speakerId.takeIf { it.startsWith(LABEL_PREFIX) }
            ?.let { Assignee.speaker(noteId, it.removePrefix(LABEL_PREFIX)) }
    }

    data class Participant(val person: Assignee) : MeetingAssigneeReference {
        override fun toAssignee(noteId: String) = person
    }

    companion object {
        /** 요청 입력의 화자 id 는 `label:{라벨}` 이다. */
        const val LABEL_PREFIX = "label:"
    }
}
