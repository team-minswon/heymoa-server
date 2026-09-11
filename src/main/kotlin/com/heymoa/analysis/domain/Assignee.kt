package com.heymoa.analysis.domain

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated

/**
 * 할 일의 담당. 사람(계정·워크스페이스 임시 참여자)이거나 회의 라벨(노트 + 화자 라벨)이다. 담당이 없으면 값 자체가 없다.
 * 회의 라벨은 저장 때 풀지 않고 조회 때 그 노트의 화자 지정으로 푼다.
 */
@Embeddable
data class Assignee(
    @Enumerated(EnumType.STRING) @Column(name = "assignee_type", length = 16) val type: AssigneeType,
    /** 계정·임시 참여자 id. 회의 라벨이면 노트 id. */
    @Column(name = "assignee_id", length = 13) val id: String,
    @Column(name = "assignee_label", length = 8) val label: String? = null,
) {
    init {
        require(id.length == 13) { "담당 id 는 13자리여야 합니다." }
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
