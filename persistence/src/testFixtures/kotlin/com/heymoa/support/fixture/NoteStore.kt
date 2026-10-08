package com.heymoa.support.fixture

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 준비·확인 코드가 노트를 저장하고 읽는 자리다(APP-978). 노트 모델은 JPA 를 모르므로 Spring Data 저장소를 직접 부르지
 * 않고 포트([NoteRepository])를 거친다 — 포트에 없는 존재 확인·id 삭제만 영속 저장소를 쓴다.
 *
 * **`save`·`saveAndFlush` 는 저장된 모델을 돌려준다.** 넘긴 인스턴스에는 id 가 채워지지 않으니 저장 뒤에 id 가 필요하면 반환값을 쓴다.
 * 모델은 변경 감지로 저장되지 않으니 상태를 바꾼 뒤에는 `save` 를 부른다. `findById` 가 [Optional] 인 것은 옛 저장소와 같은 모양으로
 * 읽히게 하려는 것이다.
 */
@Component
class NoteStore(private val noteRepository: NoteRepository, private val noteJpaRepository: NoteJpaRepository) {
    fun save(note: Note): Note = noteRepository.save(note)

    fun saveAndFlush(note: Note): Note = noteRepository.save(note).also { noteJpaRepository.flush() }

    fun findById(id: String): Optional<Note> = Optional.ofNullable(noteRepository.findById(id))

    fun findByIdForUpdate(id: String): Note? = noteRepository.findByIdForUpdate(id)

    fun existsById(id: String): Boolean = noteJpaRepository.existsById(id)

    fun deleteById(id: String) = noteJpaRepository.deleteById(id)

    fun delete(note: Note) = noteRepository.delete(note)

    fun flush() = noteJpaRepository.flush()
}
