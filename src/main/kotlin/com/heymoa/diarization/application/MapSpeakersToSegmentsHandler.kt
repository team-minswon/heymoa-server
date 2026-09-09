package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationSegmentMapping
import com.heymoa.diarization.domain.SpeakerOverlap
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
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
     * @return 실제 읽은 전사 전체의 검사 결과와 화자가 붙은 발화 수입니다.
     */
    @Transactional
    fun map(diarizationJobId: String, noteId: String): Result {
        val turns = turnRepository.findAllByJobId(diarizationJobId).map {
            SpeakerOverlap.Turn(it.speakerLabel, it.startedAtMs, it.endedAtMs)
        }
        val segments = segmentRepository.findAllByNoteIdOrderByStartedAtMs(noteId)
        val results = mutableListOf<DiarizationSegmentMapping>()
        var mapped = 0
        var contested = 0
        var widened = 0
        for ((index, segment) in segments.withIndex()) {
            val end = probeEnd(segments, index, segment).also { if (it != segment.endedAtMs) widened++ }
            // **겹침 0 이면 안 붙인다.** 가까운 화자를 끌어오지 않는다 —
            // 비어 있는 것이 틀린 이름보다 낫다
            val label = SpeakerOverlap.winner(segment.startedAtMs, end, turns)
            results += DiarizationSegmentMapping(requireNotNull(segment.id), label)
            if (label == null) continue
            segment.assignSpeaker(label)
            mapped++
            if (SpeakerOverlap.contested(segment.startedAtMs, end, turns)) contested++
        }

        // **여기서 재면 공짜다.** 이 비율이 크면 발화를 쪼갤 근거가 된다 — 지금은 이긴 쪽
        // 하나만 붙고 진 쪽의 말이 남의 이름 아래 남는다
        log.info(
            "화자 매핑 완료: jobId={}, noteId={}, turns={}, segments={}, mapped={}, contested={}, widened={}",
            diarizationJobId,
            noteId,
            turns.size,
            segments.size,
            mapped,
            contested,
            widened,
        )
        return Result(mapped, results)
    }

    data class Result(val mappedCount: Int, val segments: List<DiarizationSegmentMapping>)

    /**
     * 겹침을 볼 때 쓸 발화 끝. **저장값은 안 고친다** — 진짜 끝을 모르는데 쓰면 자막이
     * 그 값을 믿는다.
     *
     * 공급자가 프레임 하나만 정렬해 준 발화는 **끝이 가짜다.** 폭이 정확히 한 프레임인데
     * 실제 발성은 훨씬 길다 — 실측 중앙값이 1초였다 (APP-478). 시작은 믿을 수 있다.
     * 길이 0 토큰이 첫 자리에 온 적이 없고, 발성이 시작된 프레임을 정확히 집는다.
     *
     * **그래서 끝만 늘린다.** 다음 발화를 넘지 않고, 그럴듯한 발화 길이 안에서만 본다 —
     * 2초 뒤에 시작하는 turn 은 같은 발화가 아니다.
     */
    private fun probeEnd(segments: List<TranscriptSegment>, index: Int, segment: TranscriptSegment): Long {
        if (segment.endedAtMs - segment.startedAtMs != PROVIDER_FRAME_MS) return segment.endedAtMs
        val next = segments.getOrNull(index + 1)?.startedAtMs ?: Long.MAX_VALUE
        return maxOf(segment.endedAtMs, minOf(next, segment.startedAtMs + COLLAPSED_PROBE_MS))
    }

    companion object {
        /**
         * 공급자의 시각 해상도. 이 노트의 토큰 16,237 개가 **하나도 빠짐없이** 이 값의
         * 배수였다 (APP-478). 폭이 정확히 이 값이면 프레임을 하나만 받았다는 뜻이다.
         */
        private const val PROVIDER_FRAME_MS = 60L

        /**
         * 무너진 창을 앞으로 늘려 보는 한계.
         *
         * **자의적인 값이 아니다.** 실측한 합성 정답 실험에서 이 값이 가장 정확했다
         * (99.5%). 300ms 는 99.1%, 무제한은 99.0% 이면서 멀쩡한 라벨을 11 건 바꿨다.
         */
        private const val COLLAPSED_PROBE_MS = 500L
    }
}
