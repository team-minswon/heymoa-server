package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.Note
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException

class NoteRepositoryIT(private val noteJpaRepository: NoteJpaRepository) : AbstractIntegrationTest() {
    @Test
    fun `존재하지 않는 프로젝트의 노트는 저장할 수 없다`() {
        assertThatThrownBy {
            noteJpaRepository.saveAndFlush(Note.create("0HZX2K7M9Q4AB", "회의"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
