package com.heymoa.note.domain

/**
 * 계정 참여자 전체 교체의 순수 판단. 잠금·조회·저장은 서비스가 맡고, 여기는 집합 계산만 한다.
 * [current] 는 임시 참여자를 뺀 계정 참여자 id 여야 한다 — 섞으면 [removed] 에 임시 참여자가 잡힌다.
 */
class ParticipantReplacement(private val requested: Set<String>, private val current: Set<String>) {
    val added: Set<String> = requested - current
    val removed: Set<String> = current - requested

    /** 결과가 지금과 같으면 덮을 것이 없어 낡은 요청이 아니다 — 응답을 잃고 다시 보낸 경우. */
    fun isStale(expected: Set<String>?): Boolean = expected != null && expected != current && requested != current

    /** 이미 참여자면 멤버가 아니어도 남길 수 있다. 새로 붙이는 길만 멤버로 좁힌다. */
    fun notAllowed(memberIds: Set<String>): List<String> {
        val allowed = memberIds + current
        return requested.filterNot { it in allowed }
    }
}
