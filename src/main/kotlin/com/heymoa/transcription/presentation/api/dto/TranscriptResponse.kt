package com.heymoa.transcription.presentation.api.dto

import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.domain.AudioGaps
import com.heymoa.transcription.domain.TranscriptGap
import java.time.Instant

data class TranscriptResponse(
    val recording: RecordingResponse,
    val diarization: DiarizationResponse,
    val segments: List<TranscriptSegmentResponse>,
    /** 소리가 빈 구간. **겹칠 수 있고** 셋 다 유도값이다 — 저장된 표가 없다. */
    val gaps: List<GapResponse>,
    /**
     * 소리는 저장됐는데 받아쓰지 못한 구간. [gaps] 와 따로 둔다 — 옛 화면은 `PAUSE` 아닌 공백을 모두 「소리 유실」로
     * 그리므로 한 목록에 섞으면 소리가 있는데 잃었다고 말한다. 종류가 달라 겹칠 수 있다.
     */
    val transcriptGaps: List<TranscriptGapResponse>,
) {
    data class RecordingResponse(
        val startedAt: Instant,
        /** 봉인 판정. `OPEN` 은 오류가 아니라 아직 판정 전이다. */
        val seal: String,
        val durationMs: Long,
        val audioRetained: Boolean,
    )

    data class DiarizationResponse(
        val status: NoteTranscript.Diarization.Status,
        /** `MAPPED` 이전에는 빈 배열. */
        val speakers: List<SpeakerResponse>,
    )

    data class SpeakerResponse(
        val label: String,
        val speakingMs: Long,
        val segmentCount: Int,
        val representativeSegmentId: String,
        /** 붙은 참여 기록. 계정 여부와 상관없이 붙은 사람을 가리키는 값이다 */
        val assignedParticipantId: String?,
        /**
         * **지정 당시의 이름 사본이다. 없앨 값이다.**
         *
         * 원본은 같은 응답이 아니라 `GET /v1/notes/{noteId}` 의 참여자 목록이고, FK 가
         * `ON DELETE CASCADE` 라 [assignedParticipantId] 는 예외 없이 그 목록 안에 있다.
         * 사본이라 사람이 개명하면 낡고, web 의 화자 통계가 주석으로 이미 그렇게 적어 뒀다.
         *
         * **이번에 안 지운다.** web 이 표시 이름·통계 대체·아카이브 판정 세 곳에서 읽고 있어
         * 지금 빼면 화면이 깨진다. web 이 참여자 목록으로 옮겨간 뒤에 지운다.
         */
        val assignedName: String?,
        val confirmed: Boolean,
    )

    data class TranscriptSegmentResponse(
        val segmentId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
        /** 겹침이 0이면 `null`. PRO-32 가 채운다. */
        val speakerLabel: String?,
        /**
         * **이 발화에만** 사람이 붙인 참여 기록. `null` 이면 [speakerLabel] 의 지정을 따른다.
         *
         * 라벨은 맞는데 그 줄 하나만 남의 말로 붙은 경우를 위한 값이다. 값이 있으면 화면은
         * `diarization.speakers[]` 의 이름 대신 이쪽을 쓴다 — 더 좁은 범위를 사람이 나중에
         * 골랐다는 뜻이라서다.
         */
        val assignedParticipantId: String?,
    )

    data class GapResponse(
        val gapId: String,
        val kind: AudioGaps.Kind,
        val startedAtMs: Long,
        /** `PAUSE` 는 회의 축에서 점이라 두 좌표가 같다. */
        val endedAtMs: Long,
        val startedAt: Instant,
        /** 진행 중이면 `null`. */
        val endedAt: Instant?,
    )

    data class TranscriptGapResponse(
        val gapId: String,
        val kind: TranscriptGap.Kind,
        val startedAtMs: Long,
        val endedAtMs: Long,
    )

    companion object {
        /** 봉인 전을 열로 두지 않는다. `null` 을 그대로 내보내면 화면이 그것을 오류로 읽는다. */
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
