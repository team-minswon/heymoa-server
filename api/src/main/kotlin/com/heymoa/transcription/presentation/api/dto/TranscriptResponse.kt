package com.heymoa.transcription.presentation.api.dto

import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.domain.AudioGaps
import com.heymoa.transcription.domain.TranscriptGap
import java.time.Instant

data class TranscriptResponse(
    val recording: RecordingResponse,
    val diarization: DiarizationResponse,
    val segments: List<TranscriptSegmentResponse>,
    /** 소리가 빈 구간입니다. 겹칠 수 있습니다. */
    val gaps: List<GapResponse>,
    /** 소리는 저장됐는데 받아쓰지 못한 구간입니다. [gaps] 와 종류가 달라 겹칠 수 있습니다. */
    val transcriptGaps: List<TranscriptGapResponse>,
) {
    data class RecordingResponse(
        val startedAt: Instant,
        /** `OPEN` 은 오류가 아니라 아직 판정 전입니다. */
        val seal: String,
        val durationMs: Long,
        val audioRetained: Boolean,
    )

    /** [speakers] 는 `MAPPED` 이전에는 빈 배열입니다. */
    data class DiarizationResponse(val status: NoteTranscript.Diarization.Status, val speakers: List<SpeakerResponse>)

    data class SpeakerResponse(
        val label: String,
        val speakingMs: Long,
        val segmentCount: Int,
        val representativeSegmentId: String,
        val assignedParticipantId: String?,
        /** 지정 당시의 이름 사본이라 개명하면 낡습니다. 원본은 `GET /v1/notes/{noteId}` 의 참여자 목록입니다. */
        val assignedName: String?,
        val confirmed: Boolean,
    )

    data class TranscriptSegmentResponse(
        val segmentId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
        /** 겹침이 0이면 `null` 입니다. */
        val speakerLabel: String?,
        /** 이 발화에만 사람이 붙인 참여 기록입니다. 값이 있으면 [speakerLabel] 의 지정보다 이쪽을 씁니다. `null` 이면 라벨의 지정을 따릅니다. */
        val assignedParticipantId: String?,
    )

    data class GapResponse(
        val gapId: String,
        val kind: AudioGaps.Kind,
        val startedAtMs: Long,
        /** `PAUSE` 는 회의 축에서 점이라 두 좌표가 같습니다. */
        val endedAtMs: Long,
        val startedAt: Instant,
        /** 진행 중이면 `null` 입니다. */
        val endedAt: Instant?,
    )

    data class TranscriptGapResponse(
        val gapId: String,
        val kind: TranscriptGap.Kind,
        val startedAtMs: Long,
        val endedAtMs: Long,
    )

    companion object {
        private const val SEAL_OPEN = "OPEN"

        fun from(transcript: NoteTranscript): TranscriptResponse = TranscriptResponse(
            recording = RecordingResponse(
                startedAt = transcript.recording.startedAt,
                seal = transcript.recording.seal?.name ?: SEAL_OPEN,
                durationMs = transcript.recording.durationMs,
                audioRetained = transcript.recording.audioRetained,
            ),
            diarization = DiarizationResponse(
                status = transcript.diarization.status,
                speakers = transcript.diarization.speakers.map {
                    SpeakerResponse(
                        it.label,
                        it.speakingMs,
                        it.segmentCount,
                        it.representativeSegmentId,
                        it.assignedParticipantId,
                        it.assignedName,
                        it.confirmed,
                    )
                },
            ),
            segments = transcript.segments.map {
                TranscriptSegmentResponse(
                    segmentId = it.segmentId,
                    sequence = it.sequence,
                    text = it.text,
                    startedAtMs = it.startedAtMs,
                    endedAtMs = it.endedAtMs,
                    speakerLabel = it.speakerLabel,
                    assignedParticipantId = it.assignedParticipantId,
                )
            },
            gaps = transcript.gaps.map {
                GapResponse(it.gapId, it.kind, it.startedAtMs, it.endedAtMs, it.startedAt, it.endedAt)
            },
            transcriptGaps = transcript.transcriptGaps.map {
                TranscriptGapResponse(it.gapId, it.kind, it.startedAtMs, it.endedAtMs)
            },
        )
    }
}
