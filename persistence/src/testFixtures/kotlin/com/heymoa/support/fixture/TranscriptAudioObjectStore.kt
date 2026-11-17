package com.heymoa.support.fixture

import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.infra.persistence.AudioObjectJpaRepository
import org.springframework.stereotype.Component

@Component
class TranscriptAudioObjectStore(
    private val audioObjectRepository: AudioObjectRepository,
    private val audioObjectJpaRepository: AudioObjectJpaRepository,
) {
    fun saveAndFlush(audioObject: AudioObject): AudioObject =
        audioObjectRepository.save(audioObject).also { audioObjectJpaRepository.flush() }
}
