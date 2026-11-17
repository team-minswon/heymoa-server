package com.heymoa.analysis.domain

data class Assignee(
    val type: AssigneeType,
    /** 계정·임시 참여자 id 입니다. 회의 라벨이면 노트 id 입니다. */
    val id: String,
    val label: String? = null,
) {
    init {
        require((type == AssigneeType.SPEAKER_LABEL) == (label != null)) { "회의 라벨 담당만 라벨을 가집니다." }
    }

    val person: Boolean
        get() = type != AssigneeType.SPEAKER_LABEL

    companion object {
        fun user(userId: String) = Assignee(AssigneeType.USER, userId)

        fun guest(guestId: String) = Assignee(AssigneeType.GUEST, guestId)

        fun speaker(noteId: String, label: String) = Assignee(AssigneeType.SPEAKER_LABEL, noteId, label)
    }
}
