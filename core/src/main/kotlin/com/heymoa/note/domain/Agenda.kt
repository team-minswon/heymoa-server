package com.heymoa.note.domain

/**
 * 노트 안건 하나입니다. 노트의 안건 목록 전체가 정본이고, 쓸 때마다 [AgendaSettlement] 가 목록을 통째로 새로 계산합니다.
 *
 * [proposalIds] 는 소속 명제이고 문장의 근거 명제는 그 안에서만 나옵니다. [origin] 은 분석 callback 이 이 안건을 처음
 * 가리킨 임시 참조라, 같은 요청의 다음 callback 이 같은 참조를 보내면 이 안건을 이어 씁니다.
 *
 * 순수 도메인 모델입니다 — JPA 를 모릅니다. [id] 는 저장 전에는 null 입니다.
 */
data class Agenda(
    val id: String?,
    val noteId: String,
    val title: String,
    val completed: Boolean,
    val proposalIds: List<String>,
    val description: List<Sentence> = emptyList(),
    val conclusions: List<Sentence> = emptyList(),
    val openItems: List<Sentence> = emptyList(),
    val origin: Origin? = null,
    /** 한 줄 요약. 회의 뒤 분석만 채우고 회의 중에는 null 입니다. */
    val summary: String? = null,
) {
    companion object {
        const val MAX_CONTENT_LENGTH = 1_000
    }

    data class Sentence(val text: String, val proposalIds: List<String>)

    data class Origin(val requestId: String, val ref: String)

    /** [excluded] 명제(철회된 것)를 소속과 문장 근거에서 뺀 모습입니다. 읽을 때만 씁니다. */
    fun without(excluded: Set<String>): Agenda {
        fun List<Sentence>.trim() = map { it.copy(proposalIds = it.proposalIds - excluded) }
        return copy(
            proposalIds = proposalIds - excluded,
            description = description.trim(),
            conclusions = conclusions.trim(),
            openItems = openItems.trim(),
        )
    }
}
