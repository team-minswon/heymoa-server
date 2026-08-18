package com.heymoa.transcription.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

@Entity
@Table(name = "transcript_segments")
class TranscriptSegment private constructor(
    @Column(length = 13, nullable = false)
    val transcriptionSessionId: String,
    /**
     * 소속이 세션 → 노트로 옮겨졌다. `sequence` 의 범위도 노트 안이다.
     *
     * 세션 id 는 남는다 — 좌표를 역산할 수 있어야 마이그레이션을 되돌릴 수 있다.
     */
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(nullable = false)
    val sequence: Long,
    text: String,
    @Column(nullable = false)
    val startedAtMs: Long,
    @Column(nullable = false)
    val endedAtMs: Long,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false, columnDefinition = "TEXT")
    val text: String = text.trim()

    /** partial 을 이어 붙일 키. 발화 하나에 하나다. */
    @Column(length = 13)
    var utteranceId: String? = null
        protected set

    /** PRO-32 가 회의 뒤에 채운다. 겹침이 0이면 붙지 않는다. */
    @Column(length = 8)
    var speakerLabel: String? = null
        protected set

    /**
     * 화자를 붙인다 (APP-420).
     *
     * **다시 붙일 수 있다.** 재분석하면 turn 이 새로 오고 그때 답이 달라질 수 있는데,
     * 사람이 붙인 **이름**은 이 값이 아니라 `speaker_assignments` 가 갖는다 — 그래서
     * 여기를 덮어도 사람 정정이 안 사라진다.
     */
    fun assignSpeaker(label: String) {
        require(label.isNotBlank()) { "화자 라벨은 비어 있을 수 없습니다." }
        require(label.length <= MAX_SPEAKER_LABEL_LENGTH) { "화자 라벨이 너무 깁니다." }
        speakerLabel = label
    }

    /**
     * 토큰 원본 (APP-417). 단어별 시각과 confidence 가 여기 있다.
     *
     * **별도 표를 안 만든다.** 행마다 토큰 수십 개를 쓰면 쓰기가 그만큼 늘고 읽을 때 조립해야
     * 한다. 발화 행 안의 jsonb 면 한 번에 같이 온다.
     */
    @Column(columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    var tokens: String? = null
        protected set

    init {
        require(transcriptionSessionId.length == 13) { "전사 세션 ID는 13자리여야 합니다." }
        require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
        require(sequence > 0) { "전사 순서는 양수여야 합니다." }
        require(this.text.isNotEmpty()) { "확정 전사 본문은 비어 있을 수 없습니다." }
        require(startedAtMs >= 0) { "시작 시각은 음수일 수 없습니다." }
        require(endedAtMs >= 0) { "종료 시각은 음수일 수 없습니다." }
        require(endedAtMs >= startedAtMs) {
            "종료 시각은 시작 시각보다 빠를 수 없습니다."
        }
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
        ): TranscriptSegment = TranscriptSegment(
            transcriptionSessionId,
            noteId,
            sequence,
            text,
            startedAtMs,
            endedAtMs,
        ).also { it.tokens = tokens }
    }
}
