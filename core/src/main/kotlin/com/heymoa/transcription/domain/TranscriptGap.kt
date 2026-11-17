package com.heymoa.transcription.domain

import java.time.Instant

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
        TRIM,

        NOT_SENT,

        UNANSWERED,
    }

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
