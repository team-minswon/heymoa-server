package com.heymoa.transcription.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

class TranscriptionSessionRepositoryIT(
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `한 노트에는 하나의 열린 세션만 저장할 수 있다`() {
        val note = fixtures.noteOnly()
        sessionJpaRepository.saveAndFlush(ready(requireNotNull(note.id)))

        assertThatThrownBy {
            sessionJpaRepository.saveAndFlush(ready(requireNotNull(note.id)))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun ready(noteId: String): TranscriptionSession = TranscriptionSession.create(
        noteId,
        null,
        Instant.parse("2026-07-13T00:01:00Z"),
    )
}
