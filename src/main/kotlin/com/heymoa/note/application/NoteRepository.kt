package com.heymoa.note.application

import com.heymoa.note.domain.Note

interface NoteRepository {
    fun save(note: Note): Note

    fun findById(id: String): Note?

    fun findByIdForUpdate(id: String): Note?

    /** **id 순으로 잠근다.** 여러 회의를 한 번에 잡는 자리에서 순서가 엇갈리면 서로 물린다. */
    fun findAllByIdInForUpdate(ids: Collection<String>): List<Note>

    fun existsByProjectId(projectId: String): Boolean

    fun delete(note: Note)

    /** 응답에 감사 필드의 실제 저장값을 싣기 위해 현재 트랜잭션을 flush 한다. */
    fun flush()

    /** DB timestamp 정밀도로 저장된 값을 같은 관리 엔티티에 다시 읽는다. */
    fun refresh(note: Note)
}
