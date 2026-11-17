package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.Assignee

sealed interface MeetingAssigneeReference {
    fun toAssignee(noteId: String): Assignee?

    data class Speaker(val speakerId: String) : MeetingAssigneeReference {
        override fun toAssignee(noteId: String) = speakerId.takeIf { it.startsWith(LABEL_PREFIX) }
            ?.let { Assignee.speaker(noteId, it.removePrefix(LABEL_PREFIX)) }
    }

    data class Participant(val person: Assignee) : MeetingAssigneeReference {
        override fun toAssignee(noteId: String) = person
    }

    companion object {
        /** 요청 입력의 화자 id 는 `label:{라벨}` 입니다. */
        const val LABEL_PREFIX = "label:"
    }
}
