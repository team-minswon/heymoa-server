package com.heymoa.transcription.application.dto

import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.AudioGaps
import java.time.Instant

/**
 * 회의록 한 장 (APP-414 · APP-416).
 *
 * 발화만으로는 화면이 「없는 것」을 못 그린다 — 소리가 빈 구간과 봉인 여부가 같이 와야
 * 사용자가 연속인 줄로 오해하지 않는다.
 */
data class NoteTranscript(
    val recording: Recording,
    val diarization: Diarization,
    val segments: List<TranscriptSegmentProjection>,
    val gaps: List<AudioGaps.Gap>,
) {
    data class Recording(
        /** 회의 축의 원점이 되는 실제 시각. */
        val startedAt: Instant,
        /** `null` 은 오류가 아니라 **아직 판정 전**이다. */
        val seal: RecordingSeal?,
        /** 회의 축 길이. 봉인 전이면 지금까지. */
        val durationMs: Long,
        /** `false` 면 소리가 남지 않아 화자 분리를 못 한다. */
        val audioRetained: Boolean,
    )

    /**
     * 화자 분리 상태 (PRO-32). APP-416 단계에서는 항상 [Status.NOT_REQUESTED] 이고 화자가 비어 있다.
     *
     * 자리를 지금 만들어 두는 이유는 **web 이 이미 이 모양을 그리고 있기** 때문이다 —
     * 나중에 붙이면 그 사이 배포에서 화면이 죽는다.
     */
    data class Diarization(val status: Status, val speakers: List<Speaker>) {
        enum class Status { NOT_REQUESTED, ASSEMBLING, SUBMITTED, MAPPED, FAILED }

        data class Speaker(
            val label: String,
            val speakingMs: Long,
            val segmentCount: Int,
            val representativeSegmentId: String,
            val assignedParticipantId: String?,
            val assignedName: String?,
            val confirmed: Boolean,
        )

        companion object {
            val NOT_REQUESTED = Diarization(Status.NOT_REQUESTED, emptyList())
        }
    }
}
