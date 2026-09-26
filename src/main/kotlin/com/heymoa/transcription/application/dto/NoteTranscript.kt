package com.heymoa.transcription.application.dto

import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.AudioGaps
import com.heymoa.transcription.domain.TranscriptGaps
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
    /** 소리는 있는데 글자가 빈 구간 (D-15). 발화가 덮는 부분은 뺐다. */
    val transcriptGaps: List<TranscriptGaps.Gap>,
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
     * 화자 분리 상태 (PRO-32).
     *
     * 진행 단계와 결과 **두 열**을 화면이 쓰는 한 값으로 접은 것이다. `AWAITING_REVIEW + FAILED`
     * 가 정상 조합이라, 단계만 보면 실패한 회의가 성공으로 보인다.
     */
    data class Diarization(val status: Status, val speakers: List<Speaker>) {
        enum class Status { NOT_REQUESTED, ASSEMBLING, SUBMITTED, MAPPED, FAILED }

        data class Speaker(
            val label: String,
            val speakingMs: Long,
            val segmentCount: Int,
            val representativeSegmentId: String,
            /** 붙은 참여 기록. `null` 은 「참석자 중에 없다」이고, 미결정은 [confirmed]가 가른다. */
            val assignedParticipantId: String?,
            val assignedName: String?,
            val confirmed: Boolean,
        )

        companion object {
            val NOT_REQUESTED = Diarization(Status.NOT_REQUESTED, emptyList())
        }
    }
}
