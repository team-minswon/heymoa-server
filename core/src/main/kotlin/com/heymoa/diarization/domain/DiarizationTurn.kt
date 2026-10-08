package com.heymoa.diarization.domain

/**
 * 업체가 「이 구간은 이 사람」이라고 답한 것 하나 (APP-419).
 *
 * **회의 축으로 변환해서 저장한다.** 합본 좌표 그대로 두고 조인마다 변환하면, 한 번
 * 빠뜨렸을 때 **조용히 틀린다** — 값이 있고 그럴듯해서 아무도 못 알아챈다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-948). [id] 는 저장 전에는 null 이고 한 번 넣으면 바뀌지 않는다.
 */
class DiarizationTurn private constructor(
    val id: String?,
    val diarizationJobId: String,
    val noteId: String,
    val speakerLabel: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    init {
        require(speakerLabel.isNotBlank()) { "화자 라벨은 비어 있을 수 없습니다." }
        require(startedAtMs >= 0) { "turn 시작은 음수일 수 없습니다." }
        require(endedAtMs >= startedAtMs) { "turn 끝은 시작보다 앞설 수 없습니다." }
    }

    companion object {
        fun create(
            diarizationJobId: String,
            noteId: String,
            speakerLabel: String,
            startedAtMs: Long,
            endedAtMs: Long,
        ): DiarizationTurn = DiarizationTurn(null, diarizationJobId, noteId, speakerLabel, startedAtMs, endedAtMs)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            diarizationJobId: String,
            noteId: String,
            speakerLabel: String,
            startedAtMs: Long,
            endedAtMs: Long,
        ): DiarizationTurn = DiarizationTurn(id, diarizationJobId, noteId, speakerLabel, startedAtMs, endedAtMs)
    }
}
