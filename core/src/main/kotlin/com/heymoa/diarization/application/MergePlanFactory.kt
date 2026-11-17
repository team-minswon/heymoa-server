package com.heymoa.diarization.application

import com.heymoa.diarization.domain.MergePlan
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class MergePlanFactory(
    private val sessionRepository: TranscriptionSessionRepository,
    private val audioObjectRepository: AudioObjectRepository,
) {
    @Transactional(readOnly = true)
    fun of(noteId: String): MergePlan? {
        val objectsBySession = AudioObject.retain(audioObjectRepository.findAllByNoteIdOrderByCapture(noteId))
            .groupBy { it.source.transcriptionSessionId }
        val parts = sessionRepository.findAllByNoteIdOrderByStartedAt(noteId).mapNotNull { session ->
            val id = session.id ?: return@mapNotNull null
            MergePlan.Part(
                transcriptionSessionId = id,
                noteOffsetMs = session.noteOffsetMs ?: return@mapNotNull null,
                pieces = objectsBySession[id].orEmpty().map {
                    MergePlan.Piece(
                        s3Key = it.source.s3Key,
                        captureStartSamples = it.captureStartSamples,
                        samples = it.samples,
                        offsetSamples = it.offsetSamples,
                        objectSamples = it.source.bytes / CaptureContract.BYTES_PER_SAMPLE,
                    )
                },
                captureOriginSamples = session.captureOriginSamples,
            )
        }
        return runCatching { MergePlan.of(parts) }.getOrNull()
    }
}
