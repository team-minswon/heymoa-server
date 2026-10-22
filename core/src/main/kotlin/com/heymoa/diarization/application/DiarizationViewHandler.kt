package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.transcription.application.TranscriptDiarizationReader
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
    private val viewQuery: DiarizationViewQueryDao,
    private val assignmentRepository: SpeakerAssignmentRepository,
) : TranscriptDiarizationReader {
    @Transactional(readOnly = true)
    override fun of(noteId: String): NoteTranscript.Diarization {
        val job = viewQuery.jobStatus(noteId) ?: return NoteTranscript.Diarization.NOT_REQUESTED
        val status = statusOf(job.stage, job.outcome)
        if (status != NoteTranscript.Diarization.Status.MAPPED) {
            return NoteTranscript.Diarization(status, emptyList())
        }

        val turns = viewQuery.turns(job.jobId)
        // **발화에서 센다.** turn 은 업체가 준 구간이고, 사람이 보는 것은 「이 화자가 붙은
        // 문장이 몇 개인가」다. 둘이 다를 수 있고 화면이 쓰는 것은 뒤쪽이다
        //
        // **셋 다 엔티티로 읽지 않는다.** 발화는 `text`(TEXT)·`tokens`(jsonb) 를, 잡은
        // `raw_result`(jsonb, 최대 2MB) 를 같이 끌고 온다. 화면은 어느 것도 안 쓴다
        // (APP-680 · APP-682).
        //
        // **얼마나 빨라지는지는 안 적는다.** repository 스팬과 JDBC 자식 스팬의 차이를 변환
        // 시간으로 단정했던 것이 codex 리뷰에서 깨졌다 — 스레드 선점·GC·계측 오버헤드가 같은
        // 구간에 섞여 있어 분리가 안 된다
        val segmentsByLabel = viewQuery.labeledSegments(noteId).groupBy { it.speakerLabel }
        val assigned = assignmentRepository.findAssignedByNoteId(noteId).associateBy { it.speakerLabel }

        val speakers = turns.groupBy { it.speakerLabel }.map { (label, labelTurns) ->
            val segments = segmentsByLabel[label].orEmpty()
            NoteTranscript.Diarization.Speaker(
                label = label,
                speakingMs = labelTurns.sumOf { it.durationMs },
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
     * 라벨 → 지정 참석자만. 화면과 같은 「화자 분리가 `MAPPED` 일 때만」 조건이고, 아니면 `null` 이다.
     *
     * **화자 패널을 조립하지 않는다.** [of] 는 turn 전체와 라벨 붙은 발화 전체를 읽는데, 전사를 한 쪽씩 읽는
     * 외부 에이전트 도구(APP-843)가 쪽마다 그것을 다시 읽으면 긴 회의에서 이어 읽기가 부하를 줄이지 못한다.
     * `null` 지정(「참석자 중에 없다」)도 그대로 싣는다 — 이름이 없는 화자다.
     */
    @Transactional(readOnly = true)
    fun labelAssignments(noteId: String, labels: Set<String>? = null): Map<String, String?>? {
        val job = viewQuery.jobStatus(noteId) ?: return null
        if (statusOf(job.stage, job.outcome) != NoteTranscript.Diarization.Status.MAPPED) return null
        return assignmentRepository.findAssignedByNoteId(noteId, labels).associate {
            it.speakerLabel to it.participantId
        }
    }

    /**
     * 진행 단계와 결과 **두 열**을 화면이 쓰는 한 값으로 접는다.
     *
     * `AWAITING_REVIEW + FAILED` 가 정상 조합이라, 단계만 보면 실패한 회의가 성공으로 보인다.
     */
    private fun statusOf(stage: DiarizationStage, outcome: DiarizationOutcome?): NoteTranscript.Diarization.Status =
        when {
            outcome == DiarizationOutcome.FAILED -> NoteTranscript.Diarization.Status.FAILED

            // 제출 중은 업체가 받았다는 답을 아직 못 받았다. 화면에는 조립 중과 같게 보인다
            stage == DiarizationStage.READY || stage == DiarizationStage.ASSEMBLING ||
                stage == DiarizationStage.SUBMITTING ->
                NoteTranscript.Diarization.Status.ASSEMBLING

            stage == DiarizationStage.SUBMITTED -> NoteTranscript.Diarization.Status.SUBMITTED

            else -> NoteTranscript.Diarization.Status.MAPPED
        }
}
