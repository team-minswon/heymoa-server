package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.domain.AudioObject
import org.springframework.stereotype.Repository

@Repository
class AudioObjectRepositoryImpl(private val audioObjectJpaRepository: AudioObjectJpaRepository) :
    AudioObjectRepository {
    override fun save(audioObject: AudioObject): AudioObject = audioObjectJpaRepository.save(audioObject)

    override fun nextObjectSeq(transcriptionSessionId: String): Int =
        audioObjectJpaRepository.maxObjectSeq(transcriptionSessionId) + 1

    override fun existsByNoteId(noteId: String): Boolean = audioObjectJpaRepository.existsByNoteId(noteId)

    override fun findAllByNoteIdOrderByCapture(noteId: String): List<AudioObject> =
        audioObjectJpaRepository.findAllByNoteIdOrderByCapture(noteId)
}
