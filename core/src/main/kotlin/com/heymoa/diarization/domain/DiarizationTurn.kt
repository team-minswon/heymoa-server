package com.heymoa.diarization.domain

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
