package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AssigneeType

/** 조회 시점에 푼 담당. 사람은 이름과 사진을 붙이고, 한 사람으로 풀리지 않은 회의 라벨은 노트와 라벨 그대로다. */
sealed interface ResolvedAssignee {
    /** [image] 는 임시 참여자에게 항상 null 이다 — `workspace_guests` 에 사진 열이 없다. */
    data class Person(val type: AssigneeType, val id: String, val name: String, val image: String?) : ResolvedAssignee

    data class SpeakerLabel(val noteId: String, val label: String) : ResolvedAssignee
}
