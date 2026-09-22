package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.transcription.application.dto.NoteTranscript
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 전사 조회에 실을 화자 정보를 만든다 (APP-421).
 *
 * `Service` 가 아니라 `Handler` 인 이유는 **전사 조회가 부르는 조각**이어서다 —
 * 유스케이스가 아니다 (rule `architecture`).
 */
@Component
class DiarizationViewHandler(
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val speakerSegments: SpeakerSegmentQueryDao,
    private val assignmentRepository: SpeakerAssignmentRepository,
) {
    @Transactional(readOnly = true)
    fun of(noteId: String): NoteTranscript.Diarization {
        val job = jobRepository.findByNoteId(noteId) ?: return NoteTranscript.Diarization.NOT_REQUESTED
        val status = statusOf(job.stage, job.outcome)
        if (status != NoteTranscript.Diarization.Status.MAPPED) {
            return NoteTranscript.Diarization(status, emptyList())
        }

        val turns = turnRepository.findAllByJobId(requireNotNull(job.id))
        // **발화에서 센다.** turn 은 업체가 준 구간이고, 사람이 보는 것은 「이 화자가 붙은
        // 문장이 몇 개인가」다. 둘이 다를 수 있고 화면이 쓰는 것은 뒤쪽이다
        //
        // **엔티티로 읽지 않는다.** 여기서 쓰는 것은 네 값뿐인데 `TranscriptSegment` 는
        // `text`(TEXT) 와 `tokens`(jsonb, 단어별 타이밍) 를 같이 실어 온다. 전송·할당 비용을
        // 안 쓸 열에 치르고, 엔티티 적재까지 얹힌다 (APP-680).
        //
        // **얼마나 빨라지는지는 안 적는다.** 운영 트레이스의 repository 스팬 322ms 중 JDBC
        // 자식 스팬이 144ms 였는데, 그 차이를 변환 시간으로 단정했던 것이 codex 리뷰에서
        // 깨졌다 — 스레드 선점·GC·계측 오버헤드가 같은 구간에 섞여 있어 분리가 안 된다
        val segmentsByLabel = speakerSegments.labeledByNoteId(noteId).groupBy { it.speakerLabel }
        val assigned = assignmentRepository.findAssignedByNoteId(noteId).associateBy { it.speakerLabel }

        val speakers = turns.groupBy { it.speakerLabel }.map { (label, labelTurns) ->
            val segments = segmentsByLabel[label].orEmpty()
            NoteTranscript.Diarization.Speaker(
                label = label,
                speakingMs = labelTurns.sumOf { it.endedAtMs - it.startedAtMs },
                segmentCount = segments.size,
                // **가장 긴 발화가 대표다.** 목소리를 기억 못 해도 말투로 짚을 수 있다.
                // 같은 길이면 먼저 말한 것 -- 순위를 끝까지 매겨야 DB 가 주는 행 순서와
                // 무관하게 같은 답이 나온다. `maxByOrNull` 은 동점에서 먼저 온 것을 고르므로
                // 행 순서가 그대로 화면에 샌다 (APP-680 리뷰)
                representativeSegmentId = segments
                    .minWithOrNull(
                        compareByDescending<SpeakerSegmentProjection> {
                            it.durationMs
                        }.thenBy { it.startedAtMs },
                    )
                    ?.segmentId.orEmpty(),
                assignedParticipantId = assigned[label]?.participantId,
                assignedName = assigned[label]?.name,
                // **행이 있다는 것 자체가 「사람이 답했다」이다.** 「참석자 아님」도 확정이다
                confirmed = assigned.containsKey(label),
            )
        }.sortedByDescending { it.speakingMs }

        return NoteTranscript.Diarization(status, speakers)
    }

    /**
     * 진행 단계와 결과 **두 열**을 화면이 쓰는 한 값으로 접는다.
     *
     * `AWAITING_REVIEW + FAILED` 가 정상 조합이라, 단계만 보면 실패한 회의가 성공으로 보인다.
     */
    private fun statusOf(stage: DiarizationStage, outcome: DiarizationOutcome?): NoteTranscript.Diarization.Status =
        when {
            outcome == DiarizationOutcome.FAILED -> NoteTranscript.Diarization.Status.FAILED

            stage == DiarizationStage.READY || stage == DiarizationStage.ASSEMBLING ->
                NoteTranscript.Diarization.Status.ASSEMBLING

            stage == DiarizationStage.SUBMITTED -> NoteTranscript.Diarization.Status.SUBMITTED

            else -> NoteTranscript.Diarization.Status.MAPPED
        }
}
