package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.domain.AudioObject
import org.springframework.stereotype.Repository

@Repository
class AudioObjectRepositoryImpl(private val audioObjectJpaRepository: AudioObjectJpaRepository) :
    AudioObjectRepository {
    override fun save(audioObject: AudioObject): AudioObject = if (audioObject.id != null) {
        audioObject
    } else {
        audioObjectJpaRepository.save(AudioObjectEntity.from(audioObject)).toDomain()
    }

    override fun captureOriginSamples(transcriptionSessionId: String): Long? =
        audioObjectJpaRepository.findFirstByTranscriptionSessionIdOrderByFirstChunkSeqAsc(transcriptionSessionId)
            ?.captureStartSamples

    override fun findAllBySessionId(transcriptionSessionId: String): List<AudioObject> =
        audioObjectJpaRepository.findAllByTranscriptionSessionIdOrderByCaptureStartSamplesAsc(transcriptionSessionId)
            .map { it.toDomain() }

    override fun existsByNoteId(noteId: String): Boolean = audioObjectJpaRepository.existsByNoteId(noteId)

    override fun findAllByNoteIdOrderByCapture(noteId: String): List<AudioObject> =
        audioObjectJpaRepository.findAllByNoteIdOrderByCapture(noteId).map { it.toDomain() }
}
