package com.heymoa.transcription.domain

import java.time.Instant

class TranscriptSegment private constructor(
    val id: String?,
    val transcriptionSessionId: String,
    val noteId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    speakerLabel: String?,
    val tokens: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var speakerLabel: String? = speakerLabel
        private set

    fun assignSpeaker(label: String) {
        require(label.isNotBlank()) { "화자 라벨은 비어 있을 수 없습니다." }
        require(label.length <= MAX_SPEAKER_LABEL_LENGTH) { "화자 라벨이 너무 깁니다." }
        speakerLabel = label
    }

    companion object {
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
