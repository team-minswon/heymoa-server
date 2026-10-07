package com.heymoa.support.fixture

import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.infra.persistence.AudioObjectJpaRepository
import org.springframework.stereotype.Component

/**
 * 테스트 준비 코드가 S3 오디오 오브젝트 행을 저장하는 자리다(APP-954). 오브젝트 모델은 JPA 를 모르므로 포트
 * (`AudioObjectRepository`)를 거친다. 저장은 저장된 모델을 돌려주고, 넘긴 인스턴스에는 id 가 채워지지 않는다.
 * (S3 쪽 포트 `AudioObjectStore` 와 이름이 비슷하지만 다른 것이다 — 이것은 DB 행이다.)
 */
@Component
class TranscriptAudioObjectStore(
    private val audioObjectRepository: AudioObjectRepository,
    private val audioObjectJpaRepository: AudioObjectJpaRepository,
) {
    fun saveAndFlush(audioObject: AudioObject): AudioObject =
        audioObjectRepository.save(audioObject).also { audioObjectJpaRepository.flush() }
}
