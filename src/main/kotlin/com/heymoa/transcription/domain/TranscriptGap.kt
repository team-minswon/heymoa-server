package com.heymoa.transcription.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 소리는 S3 에 있는데 업체가 듣지 못한 구간 (D-15). 좌표는 회의 축 ms 다.
 *
 * [AudioGaps] 와 달리 **표로 남긴다.** 글자가 빈 자리는 침묵과 구분되지 않아 나중에 유도할 수 없다.
 * 오차는 앞뒤 수 초다 — 업체가 어디까지 들었는지는 마지막 응답이 온 순간으로만 안다.
 */
@Entity
@Table(name = "transcript_gaps")
class TranscriptGap private constructor(
    @Column(length = 13, nullable = false)
    val transcriptionSessionId: String,
    @Column(nullable = false)
    val epoch: Int,
    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    val kind: Kind,
    startedAtMs: Long,
    endedAtMs: Long,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false)
    var startedAtMs: Long = startedAtMs
        protected set

    @Column(nullable = false)
    var endedAtMs: Long = endedAtMs
        protected set

    init {
        require(startedAtMs in 0 until endedAtMs) { "전사 공백은 길이가 있어야 합니다: $startedAtMs..$endedAtMs" }
    }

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
        fun create(transcriptionSessionId: String, epoch: Int, kind: Kind, startedAtMs: Long, endedAtMs: Long) =
            TranscriptGap(transcriptionSessionId, epoch, kind, startedAtMs, endedAtMs)
    }
}
