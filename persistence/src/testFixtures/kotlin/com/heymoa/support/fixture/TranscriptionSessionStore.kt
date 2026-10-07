package com.heymoa.support.fixture

import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 준비·확인 코드가 녹음 세션을 저장하고 읽는 자리다(APP-976). 세션 모델은 JPA 를 모르므로 Spring Data 저장소를
 * 직접 부르지 않고 포트(`TranscriptionSessionRepository`)를 거친다 — 포트에 없는 목록 조회만 영속 저장소를 쓴다.
 *
 * **`saveAndFlush` 는 저장된 모델을 돌려준다.** 넘긴 인스턴스에는 id 가 채워지지 않으니 저장 뒤에 id 가 필요하면 반환값을 쓴다.
 * `findById` 가 [Optional] 인 것은 옛 저장소와 같은 모양으로 읽히게 하려는 것이다.
 */
@Component
class TranscriptionSessionStore(
    private val sessionRepository: TranscriptionSessionRepository,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
) {
    fun save(session: TranscriptionSession): TranscriptionSession = sessionRepository.save(session)

    fun saveAndFlush(session: TranscriptionSession): TranscriptionSession =
        sessionRepository.save(session).also { sessionRepository.flush() }

    fun findById(id: String): Optional<TranscriptionSession> = Optional.ofNullable(sessionRepository.findById(id))

    fun findByIdForUpdate(id: String): TranscriptionSession? = sessionRepository.findByIdForUpdate(id)

    fun findAll(): List<TranscriptionSession> = sessionJpaRepository.findAll().map { it.toDomain() }

    fun sumEndedDurationMs(noteId: String): Long = sessionRepository.sumEndedDurationMs(noteId)

    fun findActiveAbandoned(deadline: java.time.Instant) = sessionRepository.findActiveAbandoned(deadline)
}
