package com.heymoa.transcription.domain

import java.time.Instant

/**
 * 확정 발화의 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `TranscriptSegmentEntity` 가 한다(APP-954).
 *
 * [id] 와 감사 시각은 **저장 전에는 null** 이고 저장소의 `save` 가 돌려준 인스턴스에 채워진다. 화자를 붙인 뒤에는 `save` 를
 * 명시해야 반영된다 — 변경 감지로 저장되지 않는다. 저장은 화자 열만 쓰고 본문·토큰 열은 다시 쓰지 않는다(영속 모듈의 부분 갱신).
 */
class TranscriptSegment private constructor(
    val id: String?,
    val transcriptionSessionId: String,
    /**
     * 소속은 노트다. `sequence` 의 범위도 노트 안이다.
     *
     * 세션 id 도 남긴다 — 좌표를 역산할 수 있어야 노트 이관 마이그레이션을 되돌릴 수 있다.
     */
    val noteId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    speakerLabel: String?,
    /**
     * 토큰 원본. 단어별 시각과 confidence 가 여기 있다.
     *
     * 별도 표를 안 만든다. 행마다 토큰 수십 개를 쓰면 쓰기가 그만큼 늘고 읽을 때 조립해야
     * 한다. 발화 행 안의 jsonb 면 한 번에 같이 온다.
     */
    val tokens: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    /** 회의 뒤 화자 분리가 채운다. 겹침이 0이면 붙지 않는다. */
    var speakerLabel: String? = speakerLabel
        private set

    /**
     * 화자를 붙인다.
     *
     * 다시 붙일 수 있다. 재분석하면 turn 이 새로 오고 그때 답이 달라질 수 있는데,
     * 사람이 붙인 이름은 이 값이 아니라 `speaker_assignments` 가 갖는다 — 그래서
     * 여기를 덮어도 사람 정정이 안 사라진다.
     */
    fun assignSpeaker(label: String) {
        require(label.isNotBlank()) { "화자 라벨은 비어 있을 수 없습니다." }
        require(label.length <= MAX_SPEAKER_LABEL_LENGTH) { "화자 라벨이 너무 깁니다." }
        speakerLabel = label
    }

    companion object {
        /** 열 길이다. 업체 라벨(`SPEAKER_00`)을 그대로 쓰지 않고 줄여서 넣는 이유이기도 하다. */
        const val MAX_SPEAKER_LABEL_LENGTH = 8

        fun create(
            transcriptionSessionId: String,
            noteId: String,
            sequence: Long,
            text: String,
            startedAtMs: Long,
            endedAtMs: Long,
            tokens: String? = null,
        ): TranscriptSegment {
            val trimmed = text.trim()
            require(sequence > 0) { "전사 순서는 양수여야 합니다." }
            require(trimmed.isNotEmpty()) { "확정 전사 본문은 비어 있을 수 없습니다." }
            require(startedAtMs >= 0) { "시작 시각은 음수일 수 없습니다." }
            require(endedAtMs >= 0) { "종료 시각은 음수일 수 없습니다." }
            require(endedAtMs >= startedAtMs) {
                "종료 시각은 시작 시각보다 빠를 수 없습니다."
            }
            return TranscriptSegment(
                null,
                transcriptionSessionId,
                noteId,
                sequence,
                trimmed,
                startedAtMs,
                endedAtMs,
                null,
                tokens,
                null,
                null,
            )
        }

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 이미 저장된 값이라 생성 때의 검증을 다시 하지 않는다. */
        fun restore(
            id: String,
            transcriptionSessionId: String,
            noteId: String,
            sequence: Long,
            text: String,
            startedAtMs: Long,
            endedAtMs: Long,
            speakerLabel: String?,
            tokens: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ): TranscriptSegment = TranscriptSegment(
            id,
            transcriptionSessionId,
            noteId,
            sequence,
            text,
            startedAtMs,
            endedAtMs,
            speakerLabel,
            tokens,
            createdAt,
            updatedAt,
        )
    }
}
