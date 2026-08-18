package com.heymoa.diarization.application

import com.heymoa.diarization.domain.SpeakerOverlap
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * turn 을 발화에 붙인다 (APP-420).
 *
 * **매핑 규칙은 공급자와 무관하다.** pyannote 가 아니어도 이 클래스는 같은 모양이다 —
 * 회의 축 좌표 둘을 겹쳐 보는 것이 전부다.
 *
 * `Service` 가 아니라 `Handler` 인 이유는 부르는 쪽이 둘이어서다 — webhook 과 워치독이
 * 같은 매핑을 한다 (rule `architecture`).
 */
@Component
class MapSpeakersToSegmentsHandler(
    private val turnRepository: DiarizationTurnRepository,
    private val segmentRepository: TranscriptSegmentRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * @return 화자가 붙은 발화 수. 0 이면 겹친 것이 하나도 없었다는 뜻이다.
     */
    @Transactional
    fun map(diarizationJobId: String, noteId: String): Int {
        val turns = turnRepository.findAllByJobId(diarizationJobId).map {
            SpeakerOverlap.Turn(it.speakerLabel, it.startedAtMs, it.endedAtMs)
        }
        if (turns.isEmpty()) return 0

        val segments = segmentRepository.findAllByNoteIdOrderByStartedAtMs(noteId)
        var mapped = 0
        var contested = 0
        for (segment in segments) {
            // **겹침 0 이면 안 붙인다.** 가까운 화자를 끌어오지 않는다 —
            // 비어 있는 것이 틀린 이름보다 낫다
            val label = SpeakerOverlap.winner(segment.startedAtMs, segment.endedAtMs, turns) ?: continue
            segment.assignSpeaker(label)
            mapped++
            if (SpeakerOverlap.contested(segment.startedAtMs, segment.endedAtMs, turns)) contested++
        }

        // **여기서 재면 공짜다.** 이 비율이 크면 발화를 쪼갤 근거가 된다 — 지금은 이긴 쪽
        // 하나만 붙고 진 쪽의 말이 남의 이름 아래 남는다
        log.info(
            "화자 매핑 완료: jobId={}, noteId={}, turns={}, segments={}, mapped={}, contested={}",
            diarizationJobId,
            noteId,
            turns.size,
            segments.size,
            mapped,
            contested,
        )
        return mapped
    }
}
