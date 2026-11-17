package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationSegmentMapping
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.SpeakerOverlap
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptSegmentWriteHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class MapSpeakersToSegmentsHandler(
    private val segmentRepository: TranscriptSegmentRepository,
    private val segmentWriter: TranscriptSegmentWriteHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun map(diarizationJobId: String, noteId: String, savedTurns: List<DiarizationTurn>): Result {
        val turns = savedTurns.map { SpeakerOverlap.Turn(it.speakerLabel, it.startedAtMs, it.endedAtMs) }
        val segments = segmentRepository.findAllByNoteIdOrderByStartedAtMs(noteId)
        val results = mutableListOf<DiarizationSegmentMapping>()
        var mapped = 0
        var contested = 0
        var widened = 0
        for ((index, segment) in segments.withIndex()) {
            val end = SpeakerOverlap.probeEnd(
                segment.startedAtMs,
                segment.endedAtMs,
                segments.getOrNull(index + 1)?.startedAtMs,
            ).also { if (it != segment.endedAtMs) widened++ }
            val label = SpeakerOverlap.winner(segment.startedAtMs, end, turns)
            results += DiarizationSegmentMapping(requireNotNull(segment.id), label)
            if (label == null) continue
            segment.assignSpeaker(label)
            segmentWriter.save(segment)
            mapped++
            if (SpeakerOverlap.contested(segment.startedAtMs, end, turns)) contested++
        }

        log.info(
            "화자 매핑 완료: jobId={}, noteId={}, turnCount={}, segmentCount={}, mappedCount={}, contestedCount={}, widenedCount={}",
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
}
