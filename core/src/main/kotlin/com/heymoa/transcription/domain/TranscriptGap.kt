package com.heymoa.transcription.domain

import java.time.Instant

/**
 * 소리는 S3 에 있는데 업체가 듣지 못한 구간. 좌표는 회의 축 ms 다.
 *
 * [AudioGaps] 와 달리 표로 남긴다. 글자가 빈 자리는 침묵과 구분되지 않아 나중에 유도할 수 없다.
 * 오차는 앞뒤 수 초다 — 업체가 어디까지 들었는지는 마지막 응답이 온 순간으로만 안다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-954). [id] 와 감사 시각은 저장 전에는 null 이고 `save` 가 돌려준 인스턴스에 채워진다.
 * [extend] 로 늘린 뒤에는 `save` 를 명시해야 반영된다.
 */
class TranscriptGap private constructor(
    val id: String?,
    val transcriptionSessionId: String,
    val epoch: Int,
    val kind: Kind,
    startedAtMs: Long,
    endedAtMs: Long,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var startedAtMs: Long = startedAtMs
        private set

    var endedAtMs: Long = endedAtMs
        private set

    enum class Kind {
        /** 업체가 끊긴 동안 쌓인 줄에서 따라잡기(3초) 앞을 버렸다. */
        TRIM,

        /** 다시 붙은 뒤 밀려 온 조각이라 S3 로만 갔다. */
        NOT_SENT,

        /** 버린 업체 스트림이 마지막으로 답한 뒤 보낸 소리. */
        UNANSWERED,
    }

    /** 겹치거나 맞닿으면 양쪽으로 늘린다. 떨어져 있으면 false — 앞이든 뒤든 새 행이다. */
    fun extend(fromMs: Long, toMs: Long): Boolean {
        if (fromMs > endedAtMs || toMs < startedAtMs) return false
        startedAtMs = minOf(startedAtMs, fromMs)
        endedAtMs = maxOf(endedAtMs, toMs)
        return true
    }

    companion object {
        fun create(
            transcriptionSessionId: String,
            epoch: Int,
            kind: Kind,
            startedAtMs: Long,
            endedAtMs: Long,
        ): TranscriptGap {
            require(startedAtMs in 0 until endedAtMs) { "전사 공백은 길이가 있어야 합니다: $startedAtMs..$endedAtMs" }
            return TranscriptGap(null, transcriptionSessionId, epoch, kind, startedAtMs, endedAtMs, null, null)
        }

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            transcriptionSessionId: String,
            epoch: Int,
            kind: Kind,
            startedAtMs: Long,
            endedAtMs: Long,
            createdAt: Instant,
            updatedAt: Instant,
        ): TranscriptGap =
            TranscriptGap(id, transcriptionSessionId, epoch, kind, startedAtMs, endedAtMs, createdAt, updatedAt)
    }
}
