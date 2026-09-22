package com.heymoa.analysis.application

interface SpeakerAssigneeQueryDao {
    /**
     * (노트, 라벨)마다 그 라벨 발화들의 실효 참여자 집합입니다. 발화마다 발화별 지정 → 라벨 지정 순이고,
     * 둘 다 없으면 `null` 이 원소로 들어갑니다. 그 라벨의 발화가 없는 쌍은 키가 없습니다.
     */
    fun effectiveParticipants(pairs: Collection<Pair<String, String>>): Map<Pair<String, String>, Set<String?>>

    /** 그 노트에 그 라벨의 발화가 있는지 봅니다. */
    fun hasUtterance(noteId: String, label: String): Boolean
}
